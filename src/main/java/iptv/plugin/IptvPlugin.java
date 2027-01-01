package iptv.plugin;

import iptv.Encoder;
import iptv.Log;
import iptv.Recorder;
import iptv.Tuner;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * SageTV Standard plugin (id "iptvtuner"). Embedded mode runs the encoder inside the server JVM
 * with tuners on 127.0.0.1; remote mode points SageTV at an encoder running elsewhere. In both
 * modes the plugin registers the tuners, writes the guide provider file and assigns the lineup.
 */
public final class IptvPlugin implements sage.SageTVPlugin {
  static final String P = "iptvtuner/";
  static final String PROVIDER_NAME = "IPTV";
  static final String PROVIDER_FILE = "iptvtuner.xmltv.properties";
  static final String GUIDE_FILE = "iptvtuner-guide.xml";

  static final String MODE = "mode", REMOTE_HOST = "remote_host", M3U = "m3u", XMLTV = "xmltv", URL_TEMPLATE = "url_template",
      TUNERS = "tuners", BASE_PORT = "base_port", HTTP_ENABLED = "http_enabled", HTTP_PORT = "http_port", LOGOS = "logos",
      MAX_HEIGHT = "max_height", AUDIO = "audio", FFMPEG = "ffmpeg", REFRESH_HOURS = "refresh_hours",
      STALL_SECONDS = "stall_seconds", FIRST_CHANNEL = "first_channel", APPLY = "apply", REFRESH_GUIDE = "refresh_guide",
      STATUS = "status", STATUS_TUNERS = "status_tuners", SOURCES = "sources";
  /** Per-source keys for sources 2..n are these with an "_n" suffix, e.g. m3u_2. */
  static final String[] SOURCE_KEYS = { M3U, XMLTV, URL_TEMPLATE, FIRST_CHANNEL };
  static final int MAX_SOURCES = 9;
  /** Provider id used in the XMLTV provider file; SageTV's EPG data source carries the same id. */
  static final long PROVIDER_ID = 310;
  /** Internal: "name@host:port" entries this plugin has registered, so mode/host/port changes can retire them. */
  static final String REGISTERED = "registered_tuners";
  static final String[] SETTINGS_HEAD = { MODE, M3U, XMLTV, URL_TEMPLATE, SOURCES };
  static final String[] SETTINGS_TAIL = { TUNERS, REMOTE_HOST, APPLY, STATUS, STATUS_TUNERS,
      REFRESH_GUIDE, LOGOS, BASE_PORT, HTTP_ENABLED, HTTP_PORT, MAX_HEIGHT, AUDIO, FFMPEG, REFRESH_HOURS, STALL_SECONDS, FIRST_CHANNEL };

  private final sage.SageTVPluginRegistry registry;
  private Encoder encoder;
  private ScheduledExecutorService background;
  private volatile String status = "not started";
  private volatile boolean restartNeeded;

  public IptvPlugin(sage.SageTVPluginRegistry registry) {
    this.registry = registry;
  }

  // ---- settings access -------------------------------------------------------------------------

  private String get(String k, String d) { return sage.Sage.get(P + k, d); }
  private int getInt(String k, int d) { return sage.Sage.getInt(P + k, d); }
  private boolean getBool(String k, boolean d) { return sage.Sage.getBoolean(P + k, d); }
  private void put(String k, String v) { sage.Sage.put(P + k, v == null ? "" : v); }

  private boolean embedded() { return !"remote".equals(get(MODE, "embedded")); }
  private int tunerCount() { return Math.max(1, Math.min(16, getInt(TUNERS, 2))); }
  private int basePort() { return getInt(BASE_PORT, 9010); }
  private int httpPort() { return getInt(HTTP_PORT, 9090); }

  /** host:port strings SageTV connects to, one per tuner. */
  private List<String> tunerHosts() {
    List<String> hosts = new ArrayList<>();
    String host = embedded() ? "127.0.0.1" : get(REMOTE_HOST, "").trim();
    for (int i = 0; i < tunerCount(); i++) hosts.add(host + ":" + (basePort() + i));
    return hosts;
  }

  private int sourceCount() { return Math.min(MAX_SOURCES, Math.max(1, getInt(SOURCES, 1))); }

  /** Configured sources in order: source 1 from the plain keys, 2..n from the suffixed ones. Gaps are skipped. */
  private List<iptv.Source> sources() {
    List<iptv.Source> out = new ArrayList<>();
    for (int n = 1; n <= sourceCount(); n++) {
      iptv.Source src = new iptv.Source(out.size() + 1, get(key(M3U, n), ""), get(key(XMLTV, n), ""), get(key(URL_TEMPLATE, n), ""),
          getInt(key(FIRST_CHANNEL, n), defaultFirstChannel(n)));
      if (src.configured()) out.add(src);
      else if (n > 1) Log.warn("plugin", "source " + n + " is incomplete and was skipped");
    }
    return out;
  }

  static String key(String base, int n) { return n <= 1 ? base : base + "_" + n; }

  /** Later sources default to their own thousand block so numbers stay recognisable. */
  static int defaultFirstChannel(int n) { return n <= 1 ? 1 : n * 1000 + 1; }

  /** "m3u_3" -> "m3u"; plain keys are returned unchanged. */
  private static String baseKey(String k) {
    int us = k.lastIndexOf('_');
    if (us < 0) return k;
    String suffix = k.substring(us + 1);
    if (!suffix.matches("[2-9]")) return k;
    String base = k.substring(0, us);
    for (String sk : SOURCE_KEYS) if (sk.equals(base)) return base;
    return k;
  }

  private static int sourceOf(String k) {
    return baseKey(k).equals(k) ? 1 : Integer.parseInt(k.substring(k.lastIndexOf('_') + 1));
  }

  // ---- lifecycle -------------------------------------------------------------------------------

  @Override
  public void start() {
    Log.info("plugin", "starting " + version());
    background = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "iptvtuner");
      t.setDaemon(true);
      return t;
    });
    if (!configured()) {
      status = "Enter a playlist (M3U) or guide + URL template, then press Apply";
      return;
    }
    background.submit(this::startEncoder);
  }

  private boolean configured() {
    return !get(M3U, "").trim().isEmpty() || (!get(XMLTV, "").trim().isEmpty() && !get(URL_TEMPLATE, "").trim().isEmpty());
  }

  private synchronized void startEncoder() {
    stopEncoder();
    try {
      if (embedded()) {
        File[] dirs = SageBridge.recordingDirs();
        if (dirs.length == 0) throw new IOException("SageTV has no recording directory yet");
        Encoder.Settings s = new Encoder.Settings();
        s.sources = sources();
        s.recordingDir = dirs[0].getAbsolutePath();
        s.bind = "127.0.0.1";
        for (int i = 0; i < tunerCount(); i++) s.ports.add(basePort() + i);
        s.httpEnabled = getBool(HTTP_ENABLED, false);
        s.httpPort = httpPort();
        s.stateDir = new File("iptvtuner");
        s.maxHeight = getInt(MAX_HEIGHT, 1080);
        s.audio = get(AUDIO, "copy");
        s.refreshHours = getInt(REFRESH_HOURS, 6);
        s.stallSeconds = getInt(STALL_SECONDS, 20);
        s.ffmpeg = Ffmpeg.locate(get(FFMPEG, ""));
        s.guideFile = new File(GUIDE_FILE).getAbsoluteFile();
        // All SageTV recording directories are permitted destinations.
        for (int i = 1; i < dirs.length; i++) {
          s.mappings.add(new Tuner.PathMapping(dirs[i].getAbsolutePath(), dirs[i].toPath()));
        }
        Log.info("plugin", "using ffmpeg: " + s.ffmpeg);
        if (!Ffmpeg.works(s.ffmpeg)) Log.warn("plugin", "ffmpeg at '" + s.ffmpeg + "' cannot read https streams; set the ffmpeg setting");
        encoder = new Encoder(s);
        encoder.start();
        int n = encoder.lineup().channels().size();
        String err = encoder.lineup().lastError();
        status = (n == 0 && !err.isEmpty() ? "ERROR: no channels loaded - " + err : n + " channels")
            + (n > 0 && !err.isEmpty() ? " (partial: " + err + ")" : "") + "; embedded tuners on " + tunerHosts();
      } else {
        String host = get(REMOTE_HOST, "").trim();
        if (host.isEmpty()) throw new IOException("remote mode needs the encoder host");
        fetchRemoteGuide(host);
        status = "remote encoder at " + host + ":" + basePort();
      }
      registerTuners();
      writeProviderFile();
      ensureEpgImporter();
      background.scheduleWithFixedDelay(this::assignLineups, 60, 300, TimeUnit.SECONDS);
      if (!embedded()) background.scheduleWithFixedDelay(() -> fetchRemoteGuide(get(REMOTE_HOST, "").trim()),
          Math.max(1, getInt(REFRESH_HOURS, 6)), Math.max(1, getInt(REFRESH_HOURS, 6)), TimeUnit.HOURS);
      Log.info("plugin", status);
    } catch (Exception e) {
      status = "ERROR: " + e.getMessage();
      Log.warn("plugin", "start failed: " + e);
      stopEncoder();
    }
  }

  private synchronized void stopEncoder() {
    if (encoder != null) encoder.stop();
    encoder = null;
  }

  @Override
  public void stop() {
    if (background != null) background.shutdownNow();
    background = null;
    stopEncoder();
    Log.info("plugin", "stopped");
  }

  @Override
  public void destroy() {
  }

  @Override
  public void sageEvent(String eventName, @SuppressWarnings("rawtypes") Map eventVars) {
  }

  // ---- SageTV integration ----------------------------------------------------------------------

  /** Registers the tuners for the current settings and removes ones we registered earlier that no longer apply. */
  private void registerTuners() {
    int added = 0, removed = 0;
    List<String> hosts = tunerHosts();
    List<String> wanted = new ArrayList<>();
    for (int i = 0; i < hosts.size(); i++) {
      String name = SageBridge.tunerName(i + 1);
      wanted.add(name + "@" + hosts.get(i));
      if (!SageBridge.tunerRegistered(name, hosts.get(i))) {
        SageBridge.registerTuner(name, hosts.get(i));
        added++;
      }
    }
    for (String old : get(REGISTERED, "").split(",")) {
      int at = old.indexOf('@');
      if (at < 0 || wanted.contains(old)) continue;
      if (SageBridge.tunerRegistered(old.substring(0, at), old.substring(at + 1))) {
        SageBridge.unregisterTuner(old.substring(0, at), old.substring(at + 1));
        removed++;
      }
    }
    put(REGISTERED, String.join(",", wanted));
    if (added > 0 || removed > 0) {
      restartNeeded = true;
      Log.info("plugin", "registered " + added + " and removed " + removed + " tuner(s); SageTV must be restarted to apply");
    }
  }

  private void writeProviderFile() throws IOException {
    File guide = new File(GUIDE_FILE).getAbsoluteFile();
    String text = "# Written by the SageTV IPTV Tuner plugin; edit its settings instead of this file.\n"
        + "provider.name=" + PROVIDER_NAME + "\n"
        + "provider.id=" + PROVIDER_ID + "\n"
        + "xmltv.files=" + guide.getPath().replace("\\", "\\\\") + "\n"
        + "xmltv.channel.NumberTag=display-name\n"
        + "xmltv.channel.NumberTagIndex=1\n"
        + "xmltv.channel.display-name.ShortNameIndex=2\n"
        + "xmltv.channel.display-name.LongNameIndex=2\n"
        + "title.add.year=false\n"
        + "episode.name.add.episode.number=false\n"
        + "sagetv.channel.IconDownload=" + getBool(LOGOS, true) + "\n"
        + "sagetv.channel.NumberSeparator=.\n"
        + "sagetv.channel.NumberOffset=0\n"
        + "sagetv.show.Icon=true\n"
        + "log.show=false\n";
    File f = new File(PROVIDER_FILE);
    if (!f.isFile() || !new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).equals(text)) {
      Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
      Log.info("plugin", "wrote " + f);
    }
    File main = new File("xmltv.properties");
    if (!main.isFile()) {
      // The legacy importer fails before logging when this file is missing.
      Files.write(main.toPath(), ("configurations=" + PROVIDER_FILE + "\n").getBytes(StandardCharsets.UTF_8));
    }
  }

  private void ensureEpgImporter() {
    if (!SageBridge.xmltvImporterPresent()) {
      status += " | XMLTV import plugin not installed: guide data will not load";
      Log.warn("plugin", "no XMLTV importer found (install the OpenSageTV Vibe XMLTV plugin)");
      return;
    }
    if (SageBridge.epgImportPlugin().isEmpty()) {
      SageBridge.setEpgImportPlugin("xmltv.XMLTVImportPlugin");
      restartNeeded = true;
      Log.info("plugin", "registered xmltv.XMLTVImportPlugin as EPG import plugin");
    }
  }

  /** Once the tuners exist (after restart) and the guide provider is known, wire them together. */
  private void assignLineups() {
    try {
      String host = embedded() ? "127.0.0.1" : get(REMOTE_HOST, "").trim();
      List<String> inputs = SageBridge.tunerInputs(host);
      if (inputs.isEmpty()) {
        Log.info("plugin", "tuner inputs not present yet (restart pending?)");
        return;
      }
      if (!SageBridge.lineupAvailable(PROVIDER_NAME)) {
        Log.info("plugin", "guide provider " + PROVIDER_NAME + " not offered by the XMLTV importer yet");
        return;
      }
      int done = 0;
      for (String in : inputs) {
        if (!PROVIDER_NAME.equals(SageBridge.lineupOf(in))) {
          if (SageBridge.assignLineup(in, PROVIDER_NAME)) done++;
        }
      }
      if (done > 0) Log.info("plugin", "assigned lineup " + PROVIDER_NAME + " to " + done + " tuner input(s)");
    } catch (RuntimeException e) {
      Log.warn("plugin", "lineup assignment failed: " + e.getMessage());
    }
  }

  /**
   * Makes SageTV re-import our guide now. A data source that already exists is only refreshed on
   * SageTV's own schedule (hours away), so channels added on Apply would otherwise not show up.
   * Not called at startup: a boot must not trigger a full import every time.
   */
  private void forceGuideImport() {
    if (SageBridge.forceEpgUpdate(PROVIDER_ID)) Log.info("plugin", "asked SageTV to re-import the guide now");
  }

  private void fetchRemoteGuide(String host) {
    if (host.isEmpty()) return;
    try {
      byte[] xml = iptv.Http.fetch("http://" + host + ":" + httpPort() + "/epg.xml");
      File out = new File(GUIDE_FILE);
      File tmp = new File(GUIDE_FILE + ".tmp");
      Files.write(tmp.toPath(), xml);
      Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      Log.info("plugin", "fetched guide from remote encoder (" + xml.length + " bytes)");
    } catch (IOException e) {
      Log.warn("plugin", "could not fetch remote guide: " + e.getMessage());
    }
  }

  // ---- configuration UI ------------------------------------------------------------------------

  @Override
  public String[] getConfigSettings() {
    List<String> out = new ArrayList<>(java.util.Arrays.asList(SETTINGS_HEAD));
    for (int n = 2; n <= sourceCount(); n++) for (String sk : SOURCE_KEYS) out.add(key(sk, n));
    out.addAll(java.util.Arrays.asList(SETTINGS_TAIL));
    return out.toArray(new String[0]);
  }

  @Override
  public String getConfigValue(String k) {
    switch (k) {
      case MODE: return get(MODE, "embedded");
      case TUNERS: return String.valueOf(tunerCount());
      case BASE_PORT: return String.valueOf(basePort());
      case HTTP_ENABLED: return String.valueOf(getBool(HTTP_ENABLED, false));
      case LOGOS: return String.valueOf(getBool(LOGOS, true));
      case HTTP_PORT: return String.valueOf(httpPort());
      case MAX_HEIGHT: return String.valueOf(getInt(MAX_HEIGHT, 1080));
      case AUDIO: return get(AUDIO, "copy");
      case REFRESH_HOURS: return String.valueOf(getInt(REFRESH_HOURS, 6));
      case STALL_SECONDS: return String.valueOf(getInt(STALL_SECONDS, 20));
      case FIRST_CHANNEL: return String.valueOf(getInt(FIRST_CHANNEL, 1));
      case SOURCES: return String.valueOf(sourceCount());
      case APPLY: return "Apply";
      case REFRESH_GUIDE: return "Refresh";
      case STATUS: return (restartNeeded ? "RESTART SageTV to activate tuners. " : "") + status;
      case STATUS_TUNERS: return tunerStatus();
      default:
        if (FIRST_CHANNEL.equals(baseKey(k))) return String.valueOf(getInt(k, defaultFirstChannel(sourceOf(k))));
        return get(k, "");
    }
  }

  private String tunerStatus() {
    Encoder e = encoder;
    if (e == null) return embedded() ? "encoder not running" : "see the remote encoder's status page";
    StringBuilder sb = new StringBuilder();
    for (Tuner t : e.tuners()) {
      Recorder r = t.current();
      if (sb.length() > 0) sb.append("; ");
      if (r == null) {
        sb.append(t.port()).append(": idle");
      } else {
        sb.append(t.port()).append(": ").append(r.channel().name).append(" (").append(r.size() / 1048576).append(" MB)");
        if (r.size() == 0 && !r.lastError().isEmpty()) sb.append(" - ").append(r.lastError());
      }
    }
    return sb.toString();
  }

  @Override
  public String[] getConfigValues(String k) {
    return new String[] { getConfigValue(k) };
  }

  @Override
  public int getConfigType(String k) {
    switch (baseKey(k)) {
      case SOURCES: return CONFIG_INTEGER;
      case MODE: case AUDIO: return CONFIG_CHOICE;
      case TUNERS: case BASE_PORT: case HTTP_PORT: case MAX_HEIGHT: case REFRESH_HOURS: case STALL_SECONDS: case FIRST_CHANNEL: return CONFIG_INTEGER;
      case HTTP_ENABLED: case LOGOS: return CONFIG_BOOL;
      case APPLY: case REFRESH_GUIDE: return CONFIG_BUTTON;
      default: return CONFIG_TEXT;
    }
  }

  @Override
  public String[] getConfigOptions(String k) {
    if (MODE.equals(k)) return new String[] { "embedded", "remote" };
    if (AUDIO.equals(k)) return new String[] { "copy", "ac3", "aac", "mp2" };
    return null;
  }

  @Override
  public void setConfigValue(String k, String v) {
    switch (k) {
      case APPLY:
        if (background != null && configured()) background.submit(() -> { startEncoder(); forceGuideImport(); });
        else status = "Enter a playlist (M3U) or guide + URL template first";
        return;
      case REFRESH_GUIDE:
        if (encoder != null) background.submit(() -> { encoder.lineup().refreshNow(); forceGuideImport(); });
        else if (!embedded()) background.submit(() -> { fetchRemoteGuide(get(REMOTE_HOST, "").trim()); forceGuideImport(); });
        return;
      case STATUS: case STATUS_TUNERS:
        return;
      default:
        put(k, v);
    }
  }

  @Override
  public void setConfigValues(String k, String[] v) {
    if (v != null && v.length > 0) setConfigValue(k, v[0]);
  }

  @Override
  public String getConfigLabel(String k) {
    if (!baseKey(k).equals(k)) return "Source " + sourceOf(k) + ": " + getConfigLabel(baseKey(k));
    switch (k) {
      case SOURCES: return "Number of sources";
      case MODE: return "Mode";
      case M3U: return "Playlist URL (M3U)";
      case XMLTV: return "Guide URL (XMLTV)";
      case URL_TEMPLATE: return "Stream URL template";
      case TUNERS: return "Number of tuners";
      case REMOTE_HOST: return "Remote encoder host";
      case APPLY: return "Apply settings";
      case STATUS: return "Status";
      case STATUS_TUNERS: return "Tuners";
      case REFRESH_GUIDE: return "Refresh playlist and guide now";
      case BASE_PORT: return "First tuner port";
      case HTTP_ENABLED: return "Status web page";
      case LOGOS: return "Channel logos";
      case HTTP_PORT: return "Web page port";
      case MAX_HEIGHT: return "Maximum video height";
      case AUDIO: return "Audio";
      case FFMPEG: return "ffmpeg path";
      case REFRESH_HOURS: return "Guide refresh (hours)";
      case STALL_SECONDS: return "Stream stall timeout (seconds)";
      case FIRST_CHANNEL: return "First channel number";
      default: return k;
    }
  }

  @Override
  public String getConfigHelpText(String k) {
    switch (baseKey(k)) {
      case SOURCES: return "Embedded mode: add more playlists/guides (1-9). Each extra source gets its own rows below.";
      case MODE: return "embedded: tuners run inside SageTV. remote: an encoder container/jar runs elsewhere.";
      case M3U: return "http(s) URL or file of an #EXTINF playlist (tvg-id, optional tvg-chno). Leave empty when using a guide + template.";
      case XMLTV: return "XMLTV guide URL or file (.xml or .xml.gz). Used for guide data and, with a template, for channels.";
      case URL_TEMPLATE: return "Stream URL per guide channel id, e.g. https://jmp2.uk/plu-{id}.m3u8 (Pluto TV). Only without a playlist.";
      case TUNERS: return "Simultaneous recordings (1-16). Each uses one ffmpeg stream copy and the provider's bandwidth.";
      case REMOTE_HOST: return "Remote mode only: IP or hostname where the encoder runs (ports = first tuner port, +1, ...).";
      case APPLY: return "Load the playlist/guide, register tuners and the guide provider. Restart SageTV when told.";
      case STATUS: return "Details in sagetv_0.txt, lines tagged [plugin], [lineup], [tuner:port].";
      case REFRESH_GUIDE: return "Re-read the playlist and guide now instead of waiting for the next refresh.";
      case BASE_PORT: return "Tuner 1 listens here, tuner 2 on the next port, and so on.";
      case HTTP_ENABLED: return "Serve a diagnostic page with channels and tuner activity (no Jetty needed).";
      case LOGOS: return "Let the XMLTV importer download channel logos from the guide. Takes effect at the next guide import.";
      case HTTP_PORT: return "Port of the web page; in remote mode the guide is fetched from the encoder on this port.";
      case MAX_HEIGHT: return "Pick the best stream variant up to this height, e.g. 720 to save space.";
      case AUDIO: return "copy keeps the source audio (usually AAC). ac3/mp2 re-encode for clients that cannot play AAC.";
      case FFMPEG: return "Empty = auto-detect (SageTV's own ffmpeg, Vibe FFmpeg plugin, PATH).";
      case STALL_SECONDS: return "Restart the stream when no data arrives for this long; keeps SageTV from splitting recordings.";
      case FIRST_CHANNEL: return "Channels without a tvg-chno are numbered from here, in playlist order.";
      default: return "";
    }
  }

  @Override
  public void resetConfig() {
    for (String k : SETTINGS_HEAD) sage.Sage.remove(P + k);
    for (String k : SETTINGS_TAIL) sage.Sage.remove(P + k);
    for (int n = 2; n <= MAX_SOURCES; n++) for (String sk : SOURCE_KEYS) sage.Sage.remove(P + key(sk, n));
  }

  private static String version() {
    String v = IptvPlugin.class.getPackage().getImplementationVersion();
    return v == null ? "dev" : v;
  }
}
