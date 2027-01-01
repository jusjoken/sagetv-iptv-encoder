package iptv;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Records one channel to one file. ffmpeg writes MPEG-TS to a pipe and this class appends it to the
 * output file, so when ffmpeg dies (stream hiccup, ad-break discontinuity) it is restarted and the
 * file simply keeps growing: SageTV never sees a halted recording.
 */
public final class Recorder {
  static final class Options {
    String ffmpeg = "ffmpeg";
    int maxHeight = 1080;
    String audio = "copy";
    int maxRestarts = 1000;
    /** Restart ffmpeg when no bytes arrived for this long (0 = off). */
    int stallSeconds = 20;
  }

  private final String tag;
  private final Channel channel;
  private final File output;
  private final Options options;
  private final Thread worker;
  private volatile boolean stopped;
  private volatile Process process;
  private volatile int restarts;
  private volatile String lastError = "";
  private volatile long lastDataAt;
  private volatile int stalls;
  /** Wall clock of the first ffmpeg start; later starts offset their timestamps by the elapsed time. */
  private volatile long firstStartAt;

  Recorder(String tag, Channel channel, File output, Options options) {
    this.tag = tag;
    this.channel = channel;
    this.output = output;
    this.options = options;
    this.worker = new Thread(this::run, "recorder-" + tag);
    this.worker.setDaemon(true);
  }

  void start() {
    worker.start();
  }

  public File output() { return output; }
  public Channel channel() { return channel; }
  public int restarts() { return restarts; }
  public int stalls() { return stalls; }
  public String lastError() { return lastError; }

  /** The provider refused the stream outright (HTTP 401/403/404/410): retrying quickly is pointless. */
  static final class Unavailable extends IOException {
    Unavailable(String message) { super(message); }
  }
  boolean isAlive() { return worker.isAlive(); }

  public long size() {
    return output.length();
  }

  private void run() {
    long[] backoff = { 1000, 2000, 5000, 10000, 15000 };
    int attempt = 0, unavailable = 0;
    while (!stopped && attempt <= options.maxRestarts) {
      long started = System.currentTimeMillis();
      try {
        runOnce();
        unavailable = 0;
      } catch (Unavailable e) {
        lastError = e.getMessage();
        if (stopped) break;
        if (++unavailable >= 3) {
          // SageTV re-issues START on its own (~60 s without file growth); no point hammering the provider.
          Log.warn(tag, e.getMessage() + " - giving up on this request after " + unavailable + " attempts");
          break;
        }
        Log.warn(tag, e.getMessage());
      } catch (IOException e) {
        lastError = e.getMessage();
        if (!stopped) Log.warn(tag, "ffmpeg failed: " + e.getMessage());
      }
      if (stopped) break;
      long ran = System.currentTimeMillis() - started;
      if (ran > 60000) attempt = 0; // a healthy run (or a stall after one) resets the backoff
      restarts++;
      long wait = backoff[Math.min(attempt, backoff.length - 1)];
      Log.info(tag, "restarting ffmpeg in " + wait / 1000 + " s (restart #" + restarts + ")");
      attempt++;
      try {
        Thread.sleep(wait);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
  }

  /** Kills ffmpeg when the stream stops delivering data, so the restart loop can recover. */
  private Thread startWatchdog(Process p) {
    if (options.stallSeconds <= 0) return null;
    Thread t = new Thread(() -> {
      try {
        while (p.isAlive()) {
          Thread.sleep(1000);
          long idle = System.currentTimeMillis() - lastDataAt;
          if (idle > options.stallSeconds * 1000L) {
            stalls++;
            Log.warn(tag, "no data for " + idle / 1000 + " s; restarting ffmpeg (stall #" + stalls + ")");
            p.destroyForcibly();
            try {
              p.getInputStream().close(); // unblock the reader even if a child kept the pipe open
            } catch (IOException ignored) {
              // already closed
            }
            return;
          }
        }
      } catch (InterruptedException ignored) {
        // recording finished normally
      }
    }, tag + "-watchdog");
    t.setDaemon(true);
    t.start();
    return t;
  }

  /** Resolved master URL plus the index of the variant to record (-1 = not a master playlist). */
  static final class Source {
    final String url;
    final int program;
    Source(String url, int program) { this.url = url; this.program = program; }
  }

  private void runOnce() throws IOException {
    Source src = select(channel.url);
    // Both maps optional: radio entries (audio only) record instead of failing the stream map.
    String v = src.program >= 0 ? "0:p:" + src.program + ":v:0?" : "0:v:0?";
    String a = src.program >= 0 ? "0:p:" + src.program + ":a:0?" : "0:a:0?";
    List<String> cmd = new ArrayList<>();
    cmd.add(options.ffmpeg);
    cmd.addAll(Arrays.asList("-hide_banner", "-loglevel", "error", "-nostdin",
        "-user_agent", Http.userAgent,
        "-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5",
        "-fflags", "+genpts+discardcorrupt",
        "-i", src.url, "-map", v, "-map", a, "-sn", "-dn", "-c:v", "copy"));
    if ("copy".equals(options.audio)) {
      cmd.addAll(Arrays.asList("-c:a", "copy"));
    } else {
      cmd.addAll(Arrays.asList("-c:a", options.audio, "-b:a", "192k", "-ar", "48000"));
    }
    cmd.addAll(Arrays.asList("-f", "mpegts", "-mpegts_copyts", "1"));
    // Every ffmpeg run re-bases its output timestamps to 0. Appending a restarted run to the same
    // file would make the PTS jump backwards (minutes), which breaks timestamp-based seeking and
    // duration in SageTV and in transcoding players. Offsetting by the wall-clock time since the
    // recording began keeps timestamps monotonic; a stall becomes a forward gap instead.
    long now = System.currentTimeMillis();
    if (firstStartAt == 0) firstStartAt = now;
    double offset = (now - firstStartAt) / 1000.0;
    if (offset > 0) {
      cmd.addAll(Arrays.asList("-output_ts_offset", String.format(java.util.Locale.ROOT, "%.3f", offset),
          "-mpegts_flags", "+initial_discontinuity"));
    }
    cmd.add("pipe:1");
    Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
    process = p;
    lastDataAt = System.currentTimeMillis();
    Thread watchdog = startWatchdog(p);
    Log.info(tag, "ffmpeg started for channel " + channel.number + " " + channel.name + (src.program >= 0 ? " variant " + src.program : "") + " <- " + Http.strip(src.url));
    long bytes = 0;
    try (InputStream in = p.getInputStream(); OutputStream out = new FileOutputStream(output, true)) {
      byte[] buf = new byte[188 * 512];
      int n;
      while ((n = in.read(buf)) != -1) {
        out.write(buf, 0, n);
        bytes += n;
        lastDataAt = System.currentTimeMillis();
      }
    } finally {
      if (watchdog != null) watchdog.interrupt();
      try {
        if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly();
      } catch (InterruptedException e) {
        p.destroyForcibly();
        Thread.currentThread().interrupt();
      }
    }
    int code = p.exitValue();
    if (!stopped && code != 0) throw new IOException("ffmpeg exited with code " + code + " after " + bytes + " bytes");
    if (!stopped) throw new IOException("stream ended after " + bytes + " bytes");
  }

  /**
   * For an HLS master playlist, picks the highest-bandwidth variant within maxHeight and returns
   * its index (ffmpeg exposes variants as programs 0..n-1 in playlist order, each with the shared
   * audio renditions attached). Non-master sources are used as they are.
   */
  Source select(String source) throws Unavailable {
    try {
      String resolved = Http.resolve(source);
      String text = new String(Http.fetch(resolved), StandardCharsets.UTF_8);
      if (!text.contains("#EXT-X-STREAM-INF")) return new Source(resolved, -1);
      String[] lines = text.split("\\r?\\n");
      int index = -1, best = -1;
      long bestBw = -1;
      for (int i = 0; i < lines.length - 1; i++) {
        if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue;
        index++;
        long bw = attr(lines[i], ",BANDWIDTH");
        if (bw == 0) bw = attr(lines[i], ":BANDWIDTH");
        int height = 0;
        int r = lines[i].indexOf("RESOLUTION=");
        if (r >= 0) {
          String res = lines[i].substring(r + 11).split("[,\\s]")[0];
          int x = res.indexOf('x');
          if (x > 0) height = Integer.parseInt(res.substring(x + 1).replaceAll("[^0-9]", ""));
        }
        if (height > options.maxHeight && options.maxHeight > 0) continue;
        if (bw > bestBw) {
          bestBw = bw;
          best = index;
        }
      }
      return new Source(resolved, best);
    } catch (IOException | RuntimeException e) {
      String msg = String.valueOf(e.getMessage());
      if (msg.matches("HTTP 4(01|03|04|10) .*")) throw new Unavailable("stream unavailable: " + msg);
      Log.warn(tag, "variant selection failed, using the source URL: " + msg);
      return new Source(source, -1);
    }
  }

  private static long attr(String line, String name) {
    int i = line.indexOf(name + "=");
    if (i < 0) return 0;
    String v = line.substring(i + name.length() + 1).split("[,\\s]")[0];
    try {
      return Long.parseLong(v);
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  void stop() {
    stopped = true;
    Process p = process;
    if (p != null) p.destroy();
    try {
      worker.join(10000);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    if (p != null && p.isAlive()) p.destroyForcibly();
    Log.info(tag, "stopped; " + size() + " bytes written to " + output);
  }
}
