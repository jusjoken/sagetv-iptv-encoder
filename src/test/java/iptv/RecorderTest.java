package iptv;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.Assume;
import org.junit.Test;

public class RecorderTest {
  /** A provider answering 404 must not start ffmpeg at all, and the recorder must stop retrying after a few attempts. */
  @Test
  public void unavailableStreamGivesUpWithoutStartingFfmpeg() throws Exception {
    Assume.assumeTrue(!System.getProperty("os.name").toLowerCase().contains("win"));
    com.sun.net.httpserver.HttpServer http = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
    http.createContext("/", ex -> { ex.sendResponseHeaders(404, -1); ex.close(); });
    http.start();
    File dir = Files.createTempDirectory("iptv-rec").toFile();
    File fake = new File(dir, "fake-ffmpeg.sh");
    File ran = new File(dir, "ffmpeg-ran");
    Files.write(fake.toPath(), ("#!/bin/sh\ntouch '" + ran.getAbsolutePath() + "'\nexit 1\n").getBytes());
    Files.setPosixFilePermissions(fake.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"));
    Recorder.Options o = new Recorder.Options();
    o.ffmpeg = fake.getAbsolutePath();
    String url = "http://127.0.0.1:" + http.getAddress().getPort() + "/gone.m3u8";
    Recorder r = new Recorder("test", new Channel(1, "x", "X", url, "", ""), new File(dir, "out.ts"), o);
    r.start();
    try {
      long deadline = System.currentTimeMillis() + 15000;
      while (System.currentTimeMillis() < deadline && r.isAlive()) Thread.sleep(200);
      assertFalse("recorder should have given up", r.isAlive());
      assertTrue(r.lastError(), r.lastError().startsWith("stream unavailable: HTTP 404"));
      assertFalse("ffmpeg must not be started for an unavailable stream", ran.exists());
    } finally {
      r.stop();
      http.stop(0);
      for (File f : dir.listFiles()) f.delete();
      dir.delete();
    }
  }

  /** A fake ffmpeg: writes 1000 bytes, then sleeps; the watchdog must kill it and the file must keep growing. */
  @Test
  public void watchdogRestartsStalledFfmpeg() throws Exception {
    Assume.assumeTrue(!System.getProperty("os.name").toLowerCase().contains("win"));
    File dir = Files.createTempDirectory("iptv-rec").toFile();
    File fake = new File(dir, "fake-ffmpeg.sh");
    File args = new File(dir, "args.log");
    Files.write(fake.toPath(), ("#!/bin/sh\necho \"$@\" >> '" + args.getAbsolutePath() + "'\nhead -c 1000 /dev/zero\nexec sleep 30\n").getBytes());
    Files.setPosixFilePermissions(fake.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"));
    Recorder.Options o = new Recorder.Options();
    o.ffmpeg = fake.getAbsolutePath();
    o.stallSeconds = 2;
    File out = new File(dir, "out.ts");
    Recorder r = new Recorder("test", new Channel(1, "x", "X", "file:///dev/null", "", ""), out, o);
    r.start();
    try {
      long deadline = System.currentTimeMillis() + 15000;
      while (System.currentTimeMillis() < deadline && r.stalls() < 2) Thread.sleep(200);
      assertTrue("watchdog did not fire twice (stalls=" + r.stalls() + ")", r.stalls() >= 2);
      assertTrue("file did not keep growing: " + out.length(), out.length() >= 2000);
      java.util.List<String> runs = Files.readAllLines(args.toPath());
      assertTrue("expected at least two ffmpeg runs, got " + runs.size(), runs.size() >= 2);
      assertFalse("first run must not offset timestamps", runs.get(0).contains("-output_ts_offset"));
      java.util.regex.Matcher m = java.util.regex.Pattern.compile("-output_ts_offset (\\d+\\.\\d+)").matcher(runs.get(1));
      assertTrue("restart must offset timestamps by the elapsed time: " + runs.get(1), m.find());
      assertTrue("offset should be at least the stall time", Double.parseDouble(m.group(1)) >= 2.0);
      assertTrue(runs.get(1).contains("+initial_discontinuity"));
    } finally {
      r.stop();
      for (File f : dir.listFiles()) f.delete();
      dir.delete();
    }
  }
}
