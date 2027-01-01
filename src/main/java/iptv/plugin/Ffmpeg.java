package iptv.plugin;

import java.io.File;

/** Finds an ffmpeg executable: configured path, SageTV's own, the Vibe FFmpeg plugin, then PATH. */
final class Ffmpeg {
  private Ffmpeg() {}

  static String locate(String configured) {
    if (configured != null && !configured.trim().isEmpty()) return configured.trim();
    boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
    String exe = win ? "ffmpeg.exe" : "ffmpeg";
    String[] candidates = {
      exe, "plugins/opensagetv-vibe-ffmpeg/bin/" + exe, "ffmpeg/bin/" + exe, "../ffmpeg/" + exe,
      "/usr/bin/ffmpeg", "/usr/local/bin/ffmpeg"
    };
    for (String c : candidates) {
      File f = new File(c);
      if (f.isFile() && (win || f.canExecute())) return f.getAbsolutePath();
    }
    return exe; // rely on PATH
  }

  static boolean works(String ffmpeg) {
    try {
      Process p = new ProcessBuilder(ffmpeg, "-version").redirectErrorStream(true).start();
      try (java.io.InputStream in = p.getInputStream()) { while (in.read() != -1) { /* drain */ } }
      return p.waitFor() == 0;
    } catch (Exception e) {
      return false;
    }
  }
}
