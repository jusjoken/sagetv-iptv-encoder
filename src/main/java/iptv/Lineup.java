package iptv;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The merged channel list of all sources with stable numbers, plus the rewritten guide; refreshed
 * periodically. A source that fails to load keeps its previous channels so one bad provider does
 * not take the others off the air.
 */
public final class Lineup {
  private final List<Source> sources;
  private final ChannelNumbers numbers;
  private final Map<Integer, List<Channel>> perSource = new LinkedHashMap<>();
  private final Map<Integer, byte[]> guidePerSource = new LinkedHashMap<>();
  private volatile Map<Integer, Channel> byNumber = Collections.emptyMap();
  private volatile List<Channel> channels = Collections.emptyList();
  private volatile byte[] epg = new byte[0];
  private volatile long epgTime;
  private volatile String lastError = "";
  private volatile File guideFile;

  Lineup(List<Source> sources, File stateDir) {
    this.sources = new ArrayList<>(sources);
    int first = sources.isEmpty() ? 1 : sources.get(0).firstChannel;
    this.numbers = new ChannelNumbers(new File(stateDir, "channels.properties"), first);
  }

  synchronized void refresh() {
    StringBuilder errors = new StringBuilder();
    for (Source s : sources) {
      if (!s.configured()) continue;
      try {
        List<Channel> loaded = numbers.assign(Playlist.load(s), s.firstChannel);
        perSource.put(s.index, loaded);
        Log.info("lineup", loaded.size() + " channels loaded from " + s);
        if (!s.xmltv.isEmpty()) {
          Map<String, Channel> byGuideId = new LinkedHashMap<>();
          for (Channel c : loaded) byGuideId.put(guideId(s, c), c);
          String xml = new String(Http.fetch(s.xmltv), StandardCharsets.UTF_8);
          StringBuilder body = new StringBuilder(xml.length());
          // Keep what is airing now and later; see Xmltv.append for why the past is dropped.
          Xmltv.append(body, xml, byGuideId, System.currentTimeMillis() - 10 * 60 * 1000L);
          guidePerSource.put(s.index, body.toString().getBytes(StandardCharsets.UTF_8));
        } else {
          // No guide: SageTV still needs the channels, which the importer only learns from the XMLTV file.
          guidePerSource.put(s.index, Xmltv.channelsOnly(loaded).getBytes(StandardCharsets.UTF_8));
        }
      } catch (IOException | RuntimeException e) {
        if (errors.length() > 0) errors.append("; ");
        errors.append(s).append(": ").append(e);
        Log.warn("lineup", "refresh of " + s + " failed: " + e);
      }
    }
    publish();
    lastError = errors.toString();
  }

  private void publish() {
    Map<Integer, Channel> n = new LinkedHashMap<>();
    List<Channel> all = new ArrayList<>();
    for (List<Channel> list : perSource.values()) {
      for (Channel c : list) {
        if (n.putIfAbsent(c.number, c) == null) all.add(c);
        else Log.warn("lineup", "channel number " + c.number + " used twice; keeping " + n.get(c.number) + ", dropping " + c);
      }
    }
    channels = Collections.unmodifiableList(all);
    byNumber = n;
    if (guidePerSource.isEmpty()) return;
    StringBuilder xml = new StringBuilder(Xmltv.HEAD);
    for (byte[] body : guidePerSource.values()) xml.append(new String(body, StandardCharsets.UTF_8));
    xml.append("</tv>\n");
    epg = xml.toString().getBytes(StandardCharsets.UTF_8);
    epgTime = System.currentTimeMillis();
    File out = guideFile;
    if (out == null) return;
    try {
      File tmp = new File(out.getPath() + ".tmp");
      java.nio.file.Files.write(tmp.toPath(), epg);
      java.nio.file.Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      Log.info("epg", "guide written to " + out);
    } catch (IOException e) {
      Log.warn("epg", "could not write " + out + ": " + e);
    }
  }

  /** The id a channel has inside its own source's guide (the lineup id minus any source prefix). */
  private static String guideId(Source s, Channel c) {
    String prefix = s.index + ":";
    return s.index > 1 && c.id.startsWith(prefix) ? c.id.substring(prefix.length()) : c.id;
  }

  Channel byNumber(String number) {
    try {
      return byNumber.get(Integer.parseInt(number.trim()));
    } catch (NumberFormatException e) {
      return null;
    }
  }

  void setGuideFile(File f) { guideFile = f; }
  public List<Channel> channels() { return channels; }
  public List<Source> sources() { return Collections.unmodifiableList(sources); }
  byte[] epg() { return epg; }
  public long epgTime() { return epgTime; }
  public String lastError() { return lastError; }
  public void refreshNow() { refresh(); }

  String m3u() {
    StringBuilder sb = new StringBuilder("#EXTM3U\n");
    for (Channel c : channels) {
      sb.append("#EXTINF:-1 tvg-id=\"").append(c.id).append("\" tvg-chno=\"").append(c.number).append('"');
      if (!c.logo.isEmpty()) sb.append(" tvg-logo=\"").append(c.logo).append('"');
      if (!c.group.isEmpty()) sb.append(" group-title=\"").append(c.group).append('"');
      sb.append(',').append(c.name).append('\n').append(c.url).append('\n');
    }
    return sb.toString();
  }
}
