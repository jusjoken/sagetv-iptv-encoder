package iptv;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** The running encoder: lineup + tuners + optional web page. Used by Main and by the SageTV plugin. */
public final class Encoder {
  public static final class Settings {
    /** Sources in order; index 1 keeps guide ids unprefixed. */
    public List<Source> sources = new ArrayList<>();
    public String recordingDir;
    public String bind = "0.0.0.0";
    public List<Integer> ports = new ArrayList<>();
    public int httpPort = 9080;
    public boolean httpEnabled = true;
    public File stateDir = new File("state");
    public int maxHeight = 1080;
    public String audio = "copy";
    public int refreshHours = 6;
    public int stallSeconds = 20;
    public String ffmpeg = "ffmpeg";
    public List<Tuner.PathMapping> mappings = new ArrayList<>();
    public File guideFile;
  }

  private final Settings settings;
  private Lineup lineup;
  private final List<Tuner> tuners = new ArrayList<>();
  private final List<Thread> threads = new ArrayList<>();
  private Web web;
  private ScheduledExecutorService scheduler;

  public Encoder(Settings settings) {
    this.settings = settings;
  }

  public Lineup lineup() { return lineup; }
  public List<Tuner> tuners() { return Collections.unmodifiableList(tuners); }
  public boolean running() { return scheduler != null; }

  public synchronized void start() throws IOException {
    if (settings.recordingDir == null) throw new IOException("recording directory not set");
    Path root = Paths.get(settings.recordingDir).toRealPath();
    if (!java.nio.file.Files.isDirectory(root)) throw new IOException("recording dir is not a directory: " + settings.recordingDir);
    List<Path> roots = new ArrayList<>();
    roots.add(root);
    for (Tuner.PathMapping m : settings.mappings) roots.add(m.target);

    if (settings.sources.isEmpty()) throw new IOException("no source configured (playlist, or guide + stream URL template)");
    lineup = new Lineup(settings.sources, settings.stateDir);
    lineup.setGuideFile(settings.guideFile);
    lineup.refresh();
    if (lineup.channels().isEmpty()) Log.warn("main", "no channels loaded yet; will retry on the refresh schedule");

    Recorder.Options ro = new Recorder.Options();
    ro.ffmpeg = settings.ffmpeg;
    ro.maxHeight = settings.maxHeight;
    ro.audio = settings.audio;
    ro.stallSeconds = settings.stallSeconds;

    for (int port : settings.ports) tuners.add(new Tuner(settings.bind, port, lineup, roots, settings.mappings, ro));
    if (settings.httpEnabled) {
      web = new Web(settings.bind, settings.httpPort, lineup, tuners);
      web.start();
      Log.info("main", "web/EPG on http://" + settings.bind + ":" + web.port() + "/ (epg.xml, channels.m3u, status)");
    }
    scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "iptv-refresh");
      t.setDaemon(true);
      return t;
    });
    int h = Math.max(1, settings.refreshHours);
    scheduler.scheduleAtFixedRate(lineup::refresh, h, h, TimeUnit.HOURS);
    for (Tuner t : tuners) {
      Log.info("main", "tuner listening on " + settings.bind + ":" + t.port() + "; recording dir " + root);
      Thread th = new Thread(() -> {
        try { t.serve(); } catch (IOException e) { Log.warn("main", "tuner " + t.port() + " stopped: " + e); }
      }, "iptv-tuner-" + t.port());
      th.setDaemon(true);
      th.start();
      threads.add(th);
    }
  }

  public synchronized void stop() {
    for (Tuner t : tuners) {
      try { t.close(); } catch (IOException ignored) { }
    }
    tuners.clear();
    if (web != null) web.stop();
    web = null;
    if (scheduler != null) scheduler.shutdownNow();
    scheduler = null;
    threads.clear();
  }

  /** Blocks until the tuner threads end (standalone mode). */
  public void join() throws InterruptedException {
    for (Thread th : threads) th.join();
  }
}
