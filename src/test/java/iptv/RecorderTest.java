package iptv;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.Assume;
import org.junit.Test;

public class RecorderTest {
  /** A fake ffmpeg: writes 1000 bytes, then sleeps; the watchdog must kill it and the file must keep growing. */
  @Test
  public void watchdogRestartsStalledFfmpeg() throws Exception {
    Assume.assumeTrue(!System.getProperty("os.name").toLowerCase().contains("win"));
    File dir = Files.createTempDirectory("iptv-rec").toFile();
    File fake = new File(dir, "fake-ffmpeg.sh");
    Files.write(fake.toPath(), ("#!/bin/sh\nhead -c 1000 /dev/zero\nexec sleep 30\n").getBytes());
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
    } finally {
      r.stop();
      for (File f : dir.listFiles()) f.delete();
      dir.delete();
    }
  }
}
