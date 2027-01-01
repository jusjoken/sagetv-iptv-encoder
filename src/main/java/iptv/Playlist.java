package iptv;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Builds the channel list from an M3U, or from an XMLTV channel list plus a URL template. */
final class Playlist {
  private static final Pattern ATTR = Pattern.compile("([A-Za-z0-9_-]+)=\"([^\"]*)\"");
  private static final Pattern XML_CHANNEL = Pattern.compile("<channel\\s+id=\"([^\"]+)\"[^>]*>(.*?)</channel>", Pattern.DOTALL);
  private static final Pattern DISPLAY_NAME = Pattern.compile("<display-name[^>]*>(.*?)</display-name>", Pattern.DOTALL);
  private static final Pattern ICON = Pattern.compile("<icon\\s+src=\"([^\"]*)\"");

  private Playlist() {}

  /** Parses #EXTINF lines; channel numbers come from tvg-chno when present, else 0 (unassigned). */
  static List<Channel> parseM3u(String text) {
    List<Channel> out = new ArrayList<>();
    String[] lines = text.split("\\r?\\n");
    String pendingInfo = null;
    for (String raw : lines) {
      String line = raw.trim();
      if (line.isEmpty()) continue;
      if (line.startsWith("#EXTINF")) {
        pendingInfo = line;
      } else if (line.startsWith("#")) {
        continue;
      } else if (pendingInfo != null) {
        Map<String, String> attrs = new LinkedHashMap<>();
        Matcher m = ATTR.matcher(pendingInfo);
        while (m.find()) attrs.put(m.group(1).toLowerCase(), m.group(2));
        int comma = pendingInfo.lastIndexOf(',');
        String name = comma >= 0 ? pendingInfo.substring(comma + 1).trim() : "";
        if (name.isEmpty()) name = attrs.getOrDefault("tvg-name", "Channel");
        String id = attrs.getOrDefault("tvg-id", "");
        if (id.isEmpty()) id = attrs.getOrDefault("tvg-name", name);
        int number = 0;
        try {
          number = Integer.parseInt(attrs.getOrDefault("tvg-chno", "0").trim());
        } catch (NumberFormatException ignored) {
          // unassigned
        }
        out.add(new Channel(number, id, name, line, attrs.get("tvg-logo"), attrs.get("group-title")));
        pendingInfo = null;
      }
    }
    return out;
  }

  /** One channel per XMLTV <channel>; URL = template with {id} replaced. */
  static List<Channel> fromXmltv(String xml, String urlTemplate) {
    List<Channel> out = new ArrayList<>();
    Matcher m = XML_CHANNEL.matcher(xml);
    while (m.find()) {
      String id = m.group(1);
      String body = m.group(2);
      Matcher dn = DISPLAY_NAME.matcher(body);
      String name = dn.find() ? unescape(dn.group(1).trim()) : id;
      Matcher ic = ICON.matcher(body);
      String logo = ic.find() ? ic.group(1) : "";
      out.add(new Channel(0, id, name, urlTemplate.replace("{id}", id), logo, ""));
    }
    return out;
  }

  /** Channels of one source, with lineup ids (prefixed for sources after the first). */
  static List<Channel> load(Source s) throws IOException {
    List<Channel> raw = load(s.m3u, s.xmltv, s.urlTemplate);
    if (s.index <= 1) return raw;
    List<Channel> out = new ArrayList<>(raw.size());
    for (Channel c : raw) out.add(c.withId(s.lineupId(c.id)));
    return out;
  }

  static List<Channel> load(String m3u, String xmltv, String urlTemplate) throws IOException {
    if (m3u != null && !m3u.isEmpty()) {
      String text = new String(Http.fetch(m3u), StandardCharsets.UTF_8);
      if (!text.contains("#EXTINF")) throw new IOException("not an M3U playlist (no #EXTINF lines): " + describe(text));
      return parseM3u(text);
    }
    if (xmltv != null && urlTemplate != null && !xmltv.isEmpty() && !urlTemplate.isEmpty()) {
      String xml = new String(Http.fetch(xmltv), StandardCharsets.UTF_8);
      if (!xml.contains("<channel")) throw new IOException("not an XMLTV guide (no <channel> elements): " + describe(xml));
      return fromXmltv(xml, urlTemplate);
    }
    throw new IOException("Need a playlist (M3U), or a guide (XMLTV) together with a stream URL template");
  }

  /** Short, single-line summary of an unexpected document for error messages. */
  static String describe(String text) {
    String t = text.trim().replaceAll("\\s+", " ");
    if (t.regionMatches(true, 0, "<!doctype html", 0, 14) || t.regionMatches(true, 0, "<html", 0, 5)) return "HTML page (login or error page?)";
    return t.isEmpty() ? "empty response" : "starts with \"" + t.substring(0, Math.min(40, t.length())) + "\"";
  }

  static String unescape(String s) {
    return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'");
  }

  static String escape(String s) {
    StringBuilder sb = new StringBuilder();
    for (char c : s.toCharArray()) {
      switch (c) {
        case '&': sb.append("&amp;"); break;
        case '<': sb.append("&lt;"); break;
        case '>': sb.append("&gt;"); break;
        case '"': sb.append("&quot;"); break;
        default: sb.append(c);
      }
    }
    return sb.toString();
  }
}
