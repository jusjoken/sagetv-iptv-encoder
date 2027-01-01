package iptv;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/** One SageTV network-encoder tuner (one port), speaking protocol version 2. */
public final class Tuner implements AutoCloseable {
  private final String tag;
  private final ServerSocket server;
  private final Lineup lineup;
  private final List<Path> permittedRoots;
  private final List<PathMapping> mappings;
  private final Recorder.Options recorderOptions;
  private Recorder recording;
  private String lastChannel = "";

  Tuner(String bind, int port, Lineup lineup, List<Path> permittedRoots, List<PathMapping> mappings,
        Recorder.Options recorderOptions) throws IOException {
    this.tag = "tuner:" + port;
    this.lineup = lineup;
    this.permittedRoots = permittedRoots;
    this.mappings = mappings;
    this.recorderOptions = recorderOptions;
    server = new ServerSocket();
    server.bind(new InetSocketAddress(InetAddress.getByName(bind), port));
  }

  public int port() { return server.getLocalPort(); }
  public synchronized Recorder current() { return recording; }
  String lastChannel() { return lastChannel; }

  void serve() throws IOException {
    while (!server.isClosed()) {
      try {
        Socket socket = server.accept();
        Thread t = new Thread(() -> handle(socket), tag + "-client");
        t.setDaemon(true);
        t.start();
      } catch (SocketException e) {
        if (!server.isClosed()) throw e;
      }
    }
  }

  private void handle(Socket socket) {
    try (Socket s = socket;
         BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
         BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.ISO_8859_1))) {
      s.setSoTimeout(15000);
      String line;
      while ((line = in.readLine()) != null) {
        String reply;
        try {
          reply = execute(line);
        } catch (IOException | IllegalArgumentException e) {
          Log.warn(tag, "command failed: " + e.getMessage());
          reply = "ERROR " + e.getMessage().replace('\r', ' ').replace('\n', ' ');
        }
        out.write(reply);
        out.write("\r\n");
        out.flush();
      }
    } catch (java.net.SocketTimeoutException e) {
      // SageTV reconnects
    } catch (IOException e) {
      Log.warn(tag, "connection failed: " + e.getMessage());
    }
  }

  private synchronized String execute(String cmd) throws IOException {
    if (cmd.equals("VERSION")) return "2.0";
    if (cmd.equals("NOOP")) return "OK";
    if (cmd.startsWith("TUNE ") || cmd.startsWith("AUTOTUNE ")) {
      lastChannel = cmd.substring(cmd.indexOf(' ') + 1).trim();
      return lineup.byNumber(lastChannel) != null ? "OK" : (cmd.startsWith("AUTOTUNE") ? "NO_SIGNAL" : "OK");
    }
    if (cmd.startsWith("AUTOSCAN ") || cmd.startsWith("AUTOINFOSCAN ")) return "OK";
    if (cmd.startsWith("START ")) {
      String[] parts = cmd.substring(6).split("\\|", -1);
      if (parts.length < 5) throw new IllegalArgumentException("Invalid START request");
      // v2: name|channel|time|file|quality
      start(parts[1], parts[3]);
      return "OK";
    }
    if (cmd.startsWith("GET_FILE_SIZE ")) {
      Path requested = canonical(cmd.substring(14));
      if (recording == null || requested == null || !recording.output().toPath().equals(requested)) return "0";
      return Long.toString(recording.size());
    }
    if (cmd.equals("GET_SIZE")) return recording == null ? "0" : Long.toString(recording.size());
    if (cmd.equals("STOP")) {
      stop();
      return "OK";
    }
    return "ERROR Unsupported command";
  }

  private void start(String channelNumber, String requestedPath) throws IOException {
    if (recording != null) throw new IOException("A recording is already active; send STOP first");
    Channel channel = lineup.byNumber(channelNumber);
    if (channel == null) throw new IOException("Unknown channel " + channelNumber);
    Path local = translate(requestedPath);
    if (local.getParent() == null) throw new IOException("Recording path has no parent");
    Path parent = local.getParent().toRealPath();
    boolean ok = false;
    for (Path root : permittedRoots) ok |= parent.startsWith(root);
    if (!ok) throw new IOException("Recording path is outside the permitted directories: " + requestedPath);
    Path target = parent.resolve(local.getFileName());
    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) &&
        (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) || Files.size(target) != 0)) {
      throw new IOException("Refusing to overwrite an existing nonempty file: " + target);
    }
    Recorder r = new Recorder(tag, channel, target.toFile(), recorderOptions);
    r.start();
    recording = r;
    lastChannel = channelNumber;
    Log.info(tag, "START channel " + channel + " -> " + target);
  }

  private void stop() {
    if (recording == null) return;
    recording.stop();
    recording = null;
  }

  private Path translate(String requested) throws IOException {
    for (PathMapping m : mappings) {
      Path p = m.apply(requested);
      if (p != null) return p;
    }
    Path p = Paths.get(requested);
    if (!p.isAbsolute()) throw new IOException("Recording path must be absolute or match a --map prefix: " + requested);
    return p.toAbsolutePath().normalize();
  }

  private Path canonical(String requested) {
    try {
      Path local = translate(requested);
      return local.getParent() == null ? null : local.getParent().toRealPath().resolve(local.getFileName());
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  @Override
  public synchronized void close() throws IOException {
    stop();
    server.close();
  }

  /** Rewrites a SageTV-side path prefix into a local directory (same rules as sagetv-test-encoder). */
  public static final class PathMapping {
    final String prefix;
    final Path target;
    private final boolean ignoreCase;

    public PathMapping(String prefix, Path target) throws IOException {
      this.prefix = prefix;
      this.target = target.toRealPath();
      this.ignoreCase = prefix.indexOf('\\') >= 0 || prefix.matches("^[A-Za-z]:.*");
    }

    public static PathMapping parse(String spec) throws IOException {
      int eq = spec.lastIndexOf('=');
      if (eq <= 0 || eq == spec.length() - 1) throw new IllegalArgumentException("Mapping must be <prefix>=<dir>: " + spec);
      return new PathMapping(spec.substring(0, eq), Paths.get(spec.substring(eq + 1)));
    }

    Path apply(String requested) {
      if (!requested.regionMatches(ignoreCase, 0, prefix, 0, prefix.length())) return null;
      String rest = requested.substring(prefix.length()).replace('\\', '/');
      while (rest.startsWith("/")) rest = rest.substring(1);
      Path local = target;
      for (String seg : rest.split("/")) {
        if (seg.isEmpty() || seg.equals(".")) continue;
        if (seg.equals("..")) return null;
        local = local.resolve(seg);
      }
      return local;
    }
  }
}
