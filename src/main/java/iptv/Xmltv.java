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
  private static final Pattern STOP = Pattern.compile("\\bstop=\"(\\d{14})\\s*([+-]\\d{4})?\"");

  private Xmltv() {}

  static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"sagetv-iptv-encoder\">\n";

  /** Single-source convenience: header + body + closing tag. */
  static String rewrite(String xml, Map<String, Channel> byGuideId) {
    StringBuilder out = new StringBuilder(HEAD);
    append(out, xml, byGuideId, 0);
    return out.append("</tv>\n").toString();
  }

  /**
   * Appends the channels and programmes of one source to {@code out}. {@code byGuideId} maps the
   * source's own channel ids to lineup channels (whose id may carry a source prefix); both the
   * channel element and each programme's channel attribute are written with the lineup id.
   * Programmes that ended before {@code cutoffMs} (epoch ms; 0 = keep all) are dropped: schedules of
   * looping IPTV channels drift between guide generations, and re-importing the past would rewrite
   * the episode data of airings that have already been recorded.
   */
  static void append(StringBuilder out, String xml, Map<String, Channel> byGuideId, long cutoffMs) {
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
    int programmes = 0, dropped = 0;
    Matcher p = PROGRAMME.matcher(xml);
    while (p.find()) {
      Channel ch = byGuideId.get(p.group(1));
      if (ch == null) continue;
      String prog = p.group();
      if (cutoffMs > 0) {
        long stop = stopTime(prog);
        if (stop > 0 && stop < cutoffMs) {
          dropped++;
          continue;
        }
      }
      programmes++;
      if (!ch.id.equals(p.group(1))) {
        prog = prog.replaceFirst("channel=\"" + Pattern.quote(p.group(1)) + "\"",
            Matcher.quoteReplacement("channel=\"" + Playlist.escape(ch.id) + "\""));
      }
      out.append("  ").append(prog).append('\n');
    }
    Log.info("epg", "guide rewritten: " + channels + " channels, " + programmes + " programmes"
        + (dropped > 0 ? " (" + dropped + " already ended, dropped)" : ""));
  }

  /** Channel elements (number first, then name and logo) for a source that has no guide. */
  static String channelsOnly(java.util.List<Channel> channels) {
    StringBuilder out = new StringBuilder();
    for (Channel ch : channels) {
      out.append("  <channel id=\"").append(Playlist.escape(ch.id)).append("\">\n");
      out.append("    <display-name>").append(ch.number).append("</display-name>\n");
      out.append("    <display-name>").append(Playlist.escape(ch.name)).append("</display-name>\n");
      if (!ch.logo.isEmpty()) out.append("    <icon src=\"").append(Playlist.escape(ch.logo)).append("\"/>\n");
      out.append("  </channel>\n");
    }
    Log.info("epg", "guide rewritten: " + channels.size() + " channels without programme data");
    return out.toString();
  }

  /** Epoch ms of the programme's stop attribute, or 0 when absent/unparseable. */
  static long stopTime(String programme) {
    Matcher m = STOP.matcher(programme);
    if (!m.find()) return 0;
    try {
      String s = m.group(1);
      java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
      c.clear();
      c.set(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(4, 6)) - 1, Integer.parseInt(s.substring(6, 8)),
          Integer.parseInt(s.substring(8, 10)), Integer.parseInt(s.substring(10, 12)), Integer.parseInt(s.substring(12, 14)));
      long t = c.getTimeInMillis();
      if (m.group(2) != null) {
        int sign = m.group(2).charAt(0) == '-' ? -1 : 1;
        int off = Integer.parseInt(m.group(2).substring(1, 3)) * 60 + Integer.parseInt(m.group(2).substring(3, 5));
        t -= sign * off * 60000L;
      }
      return t;
    } catch (RuntimeException e) {
      return 0;
    }
  }
}
