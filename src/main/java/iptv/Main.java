package iptv;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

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

    Encoder.Settings es = new Encoder.Settings();
    es.m3u = m3u == null ? "" : m3u;
    es.xmltv = xmltv == null ? "" : xmltv;
    es.urlTemplate = template == null ? "" : template;
    es.recordingDir = recordingDir;
    es.bind = bind;
    for (String p : ports.split(",")) es.ports.add(Integer.parseInt(p.trim()));
    es.httpPort = httpPort;
    es.stateDir = new File(stateDir);
    es.firstChannel = firstChannel;
    es.maxHeight = maxHeight;
    es.audio = audio;
    es.refreshHours = refreshHours;
    es.stallSeconds = stallSeconds;
    es.ffmpeg = ffmpeg;
    es.mappings = mappings;
    Encoder encoder = new Encoder(es);
    encoder.start();
    Runtime.getRuntime().addShutdownHook(new Thread(encoder::stop));
    encoder.join();
  }
}
