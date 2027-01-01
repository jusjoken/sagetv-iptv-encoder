package iptv.plugin;

import iptv.Log;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Finds an ffmpeg that can read HTTPS/HLS. SageTV's own server/ffmpeg is a 2010 build without TLS,
 * so candidates are validated (`-protocols` must list https) rather than just found.
 */
final class Ffmpeg {
  private Ffmpeg() {}

  static String locate(String configured) {
    if (configured != null && !configured.trim().isEmpty()) return configured.trim();
    boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
    String exe = win ? "ffmpeg.exe" : "ffmpeg";
    List<String> candidates = new ArrayList<>();
    // OpenSageTV Vibe FFmpeg plugin (modern build) first
    candidates.add("plugins/SageTVFFmpegPlugin/runtime/" + (win ? "ffmpeg.real.exe" : "ffmpeg.real"));
    candidates.add("plugins/SageTVFFmpegPlugin/runtime/" + exe);
    candidates.add(exe); // PATH
    candidates.add("/usr/bin/ffmpeg");
    candidates.add("/usr/local/bin/ffmpeg");
    candidates.add("ffmpeg/bin/" + exe);
    candidates.add("../ffmpeg/" + exe);
    candidates.add("C:\\ffmpeg\\bin\\ffmpeg.exe");
    candidates.add("./" + exe); // SageTV's own, last resort (validated like the others)
    for (String c : candidates) {
      if (c.contains("/") || c.contains("\\")) {
        File f = new File(c);
        if (!f.isFile()) continue;
        if (supportsHttps(f.getAbsolutePath())) return f.getAbsolutePath();
      } else if (supportsHttps(c)) {
        return c;
      }
    }
    Log.warn("plugin", "no ffmpeg with https support found; install the OpenSageTV Vibe FFmpeg plugin or set the ffmpeg path");
    return exe;
  }

  static boolean works(String ffmpeg) {
    return supportsHttps(ffmpeg);
  }

  static boolean supportsHttps(String ffmpeg) {
    try {
      Process p = new ProcessBuilder(ffmpeg, "-protocols").redirectErrorStream(true).start();
      StringBuilder sb = new StringBuilder();
      try (InputStream in = p.getInputStream()) {
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) if (sb.length() < 65536) sb.append(new String(buf, 0, n));
      }
      if (!p.waitFor(20, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return false;
      }
      return sb.toString().matches("(?s).*\\bhttps\\b.*");
    } catch (Exception e) {
      return false;
    }
  }
}
