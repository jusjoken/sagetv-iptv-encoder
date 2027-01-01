package iptv;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites an XMLTV document so SageTV's XMLTV import plugin gets the encoder's channel numbers:
 * each kept channel starts with a display-name holding the number, and channels/programmes not in
 * the lineup are dropped.
 */
final class Xmltv {
  private static final Pattern HEADER = Pattern.compile("^(.*?<tv[^>]*>)", Pattern.DOTALL);
  private static final Pattern CHANNEL = Pattern.compile("<channel\\s+id=\"([^\"]+)\"[^>]*>(.*?)</channel>", Pattern.DOTALL);
  private static final Pattern PROGRAMME = Pattern.compile("<programme\\s[^>]*?channel=\"([^\"]+)\"[^>]*>.*?</programme>", Pattern.DOTALL);

  private Xmltv() {}

  static String rewrite(String xml, Map<String, Channel> byId) {
    StringBuilder out = new StringBuilder(xml.length());
    Matcher h = HEADER.matcher(xml);
    out.append(h.find() ? h.group(1) : "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"sagetv-iptv-encoder\">").append('\n');
    int channels = 0;
    Matcher c = CHANNEL.matcher(xml);
    while (c.find()) {
      Channel ch = byId.get(c.group(1));
      if (ch == null) continue;
      channels++;
      out.append("  <channel id=\"").append(Playlist.escape(ch.id)).append("\">\n");
      out.append("    <display-name>").append(ch.number).append("</display-name>\n");
      out.append("    <display-name>").append(ch.number).append(' ').append(Playlist.escape(ch.name)).append("</display-name>\n");
      out.append(c.group(2).trim()).append('\n');
      out.append("  </channel>\n");
    }
    int programmes = 0;
    Matcher p = PROGRAMME.matcher(xml);
    while (p.find()) {
      if (!byId.containsKey(p.group(1))) continue;
      programmes++;
      out.append("  ").append(p.group()).append('\n');
    }
    out.append("</tv>\n");
    Log.info("epg", "guide rewritten: " + channels + " channels, " + programmes + " programmes");
    return out.toString();
  }
}
