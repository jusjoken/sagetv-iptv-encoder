package iptv;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class Main {
  private Main() {}

  private static void usage(String error) {
    if (error != null) System.err.println("Error: " + error);
    System.err.println("Usage: java -jar sagetv-iptv-encoder.jar [options]");
    System.err.println("  --m3u <url|file>          playlist (#EXTINF with tvg-id / tvg-chno)");
    System.err.println("  --xmltv <url|file>        XMLTV guide; served rewritten at /epg.xml");
    System.err.println("  --url-template <tmpl>     build the playlist from the XMLTV channel ids, {id} is replaced");
    System.err.println("  --recording-dir <dir>     directory SageTV records into (required)");
    System.err.println("  --ports <p1,p2,...>       one tuner per port (default 9010,9011)");
    System.err.println("  --http-port <port>        web/EPG port (default 9080)");
    System.err.println("  --bind <address>          listen address (default 0.0.0.0)");
    System.err.println("  --map <prefix>=<dir>      rewrite SageTV-side paths; repeatable");
    System.err.println("  --state-dir <dir>         where channel numbers are persisted (default ./state)");
    System.err.println("  --first-channel <n>       first number assigned to channels without tvg-chno (default 1)");
    System.err.println("  --max-height <px>         highest HLS variant to pick (default 1080)");
    System.err.println("  --audio copy|ac3|mp2      audio handling (default copy)");
    System.err.println("  --refresh-hours <h>       playlist/guide refresh interval (default 6)");
    System.err.println("  --stall-seconds <s>       restart ffmpeg after this long without data (default 20, 0 = off)");
    System.err.println("  --ffmpeg <executable>     default: ffmpeg on PATH");
    System.err.println("  --user-agent <ua>         User-Agent for playlist and stream requests");
    System.exit(2);
  }

  public static void main(String[] args) throws Exception {
    String m3u = null, xmltv = null, template = null, recordingDir = null;
    String ports = "9010,9011", bind = "0.0.0.0", stateDir = "state", audio = "copy", ffmpeg = "ffmpeg";
    int httpPort = 9080, firstChannel = 1, maxHeight = 1080, refreshHours = 6, stallSeconds = 20;
    List<Tuner.PathMapping> mappings = new ArrayList<>();
    for (int i = 0; i < args.length; i++) {
      String a = args[i];
      if (a.equals("-h") || a.equals("--help")) usage(null);
      if (i + 1 >= args.length) usage(a + " requires a value");
      String v = args[++i];
      switch (a) {
        case "--m3u": m3u = v; break;
        case "--xmltv": xmltv = v; break;
        case "--url-template": template = v; break;
        case "--recording-dir": recordingDir = v; break;
        case "--ports": ports = v; break;
        case "--http-port": httpPort = Integer.parseInt(v); break;
        case "--bind": bind = v; break;
        case "--map": mappings.add(Tuner.PathMapping.parse(v)); break;
        case "--state-dir": stateDir = v; break;
        case "--first-channel": firstChannel = Integer.parseInt(v); break;
        case "--max-height": maxHeight = Integer.parseInt(v); break;
        case "--audio": audio = v; break;
        case "--refresh-hours": refreshHours = Integer.parseInt(v); break;
        case "--stall-seconds": stallSeconds = Integer.parseInt(v); break;
        case "--ffmpeg": ffmpeg = v; break;
        case "--user-agent": Http.userAgent = v; break;
        default: usage("Unknown option " + a);
      }
    }
    if (recordingDir == null) usage("--recording-dir is required");
    if ((m3u == null || m3u.isEmpty()) && (xmltv == null || template == null)) usage("need --m3u, or --xmltv with --url-template");
    if (!audio.matches("copy|ac3|mp2|aac")) usage("--audio must be copy, ac3, mp2 or aac");

    Path root = Paths.get(recordingDir).toRealPath();
    if (!java.nio.file.Files.isDirectory(root)) usage("recording dir is not a directory: " + recordingDir);
    List<Path> roots = new ArrayList<>();
    roots.add(root);
    for (Tuner.PathMapping m : mappings) roots.add(m.target);

    Lineup lineup = new Lineup(m3u, xmltv, template, new File(stateDir), firstChannel);
    lineup.refresh();
    if (lineup.channels().isEmpty()) Log.warn("main", "no channels loaded yet; will retry on the refresh schedule");

    Recorder.Options ro = new Recorder.Options();
    ro.ffmpeg = ffmpeg;
    ro.maxHeight = maxHeight;
    ro.audio = audio;
    ro.stallSeconds = stallSeconds;

    List<Tuner> tuners = new ArrayList<>();
    for (String p : ports.split(",")) {
      tuners.add(new Tuner(bind, Integer.parseInt(p.trim()), lineup, roots, mappings, ro));
    }
    Web web = new Web(bind, httpPort, lineup, tuners);
    web.start();
    Log.info("main", "web/EPG on http://" + bind + ":" + web.port() + "/ (epg.xml, channels.m3u, status)");

    ScheduledExecutorService sched = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "refresh");
      t.setDaemon(true);
      return t;
    });
    sched.scheduleAtFixedRate(lineup::refresh, refreshHours, refreshHours, TimeUnit.HOURS);

    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      for (Tuner t : tuners) {
        try { t.close(); } catch (IOException ignored) { }
      }
      web.stop();
    }));
    List<Thread> threads = new ArrayList<>();
    for (Tuner t : tuners) {
      Log.info("main", "tuner listening on " + bind + ":" + t.port() + "; recording dir " + root);
      Thread th = new Thread(() -> {
        try { t.serve(); } catch (IOException e) { Log.warn("main", "tuner " + t.port() + " stopped: " + e); }
      }, "tuner-" + t.port());
      th.start();
      threads.add(th);
    }
    for (Thread th : threads) th.join();
  }
}
