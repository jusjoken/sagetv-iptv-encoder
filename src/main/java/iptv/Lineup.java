package iptv;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The channel list with numbers, plus the rewritten guide; refreshed periodically. */
public final class Lineup {
  private final String m3u;
  private final String xmltv;
  private final String urlTemplate;
  private final ChannelNumbers numbers;
  private volatile Map<Integer, Channel> byNumber = Collections.emptyMap();
  private volatile Map<String, Channel> byId = Collections.emptyMap();
  private volatile List<Channel> channels = Collections.emptyList();
  private volatile byte[] epg = new byte[0];
  private volatile long epgTime;
  private volatile String lastError = "";
  private volatile File guideFile;

  Lineup(String m3u, String xmltv, String urlTemplate, File stateDir, int firstChannel) {
    this.m3u = m3u;
    this.xmltv = xmltv;
    this.urlTemplate = urlTemplate;
    this.numbers = new ChannelNumbers(new File(stateDir, "channels.properties"), firstChannel);
  }

  synchronized void refresh() {
    try {
      List<Channel> loaded = numbers.assign(Playlist.load(m3u, xmltv, urlTemplate));
      Map<Integer, Channel> n = new LinkedHashMap<>();
      Map<String, Channel> i = new LinkedHashMap<>();
      for (Channel c : loaded) {
        n.put(c.number, c);
        i.put(c.id, c);
      }
      channels = Collections.unmodifiableList(loaded);
      byNumber = n;
      byId = i;
      Log.info("lineup", loaded.size() + " channels loaded");
      if (xmltv != null && !xmltv.isEmpty()) {
        String xml = new String(Http.fetch(xmltv), StandardCharsets.UTF_8);
        epg = Xmltv.rewrite(xml, i).getBytes(StandardCharsets.UTF_8);
        epgTime = System.currentTimeMillis();
        File out = guideFile;
        if (out != null) {
          File tmp = new File(out.getPath() + ".tmp");
          java.nio.file.Files.write(tmp.toPath(), epg);
          java.nio.file.Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
          Log.info("epg", "guide written to " + out);
        }
      }
      lastError = "";
    } catch (IOException | RuntimeException e) {
      lastError = e.toString();
      Log.warn("lineup", "refresh failed: " + e);
    }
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
