package iptv;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites an XMLTV document so SageTV's XMLTV import plugin gets the encoder's channel numbers:
 * each kept channel's first display-name is its number (original names follow), and
 * channels/programmes not in the lineup are dropped.
 */
final class Xmltv {
  private static final Pattern CHANNEL = Pattern.compile("<channel\\s+id=\"([^\"]+)\"[^>]*>(.*?)</channel>", Pattern.DOTALL);
  private static final Pattern PROGRAMME = Pattern.compile("<programme\\s[^>]*?channel=\"([^\"]+)\"[^>]*>.*?</programme>", Pattern.DOTALL);

  private Xmltv() {}

  static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"sagetv-iptv-encoder\">\n";

  /** Single-source convenience: header + body + closing tag. */
  static String rewrite(String xml, Map<String, Channel> byGuideId) {
    StringBuilder out = new StringBuilder(HEAD);
    append(out, xml, byGuideId);
    return out.append("</tv>\n").toString();
  }

  /**
   * Appends the channels and programmes of one source to {@code out}. {@code byGuideId} maps the
   * source's own channel ids to lineup channels (whose id may carry a source prefix); both the
   * channel element and each programme's channel attribute are written with the lineup id.
   */
  static void append(StringBuilder out, String xml, Map<String, Channel> byGuideId) {
    int channels = 0;
    Matcher c = CHANNEL.matcher(xml);
    while (c.find()) {
      Channel ch = byGuideId.get(c.group(1));
      if (ch == null) continue;
      channels++;
      out.append("  <channel id=\"").append(Playlist.escape(ch.id)).append("\">\n");
      out.append("    <display-name>").append(ch.number).append("</display-name>\n");
      out.append("    ").append(c.group(2).trim()).append('\n');
      out.append("  </channel>\n");
    }
    int programmes = 0;
    Matcher p = PROGRAMME.matcher(xml);
    while (p.find()) {
      Channel ch = byGuideId.get(p.group(1));
      if (ch == null) continue;
      programmes++;
      String prog = p.group();
      if (!ch.id.equals(p.group(1))) {
        prog = prog.replaceFirst("channel=\"" + Pattern.quote(p.group(1)) + "\"",
            Matcher.quoteReplacement("channel=\"" + Playlist.escape(ch.id) + "\""));
      }
      out.append("  ").append(prog).append('\n');
    }
    Log.info("epg", "guide rewritten: " + channels + " channels, " + programmes + " programmes");
  }
}
