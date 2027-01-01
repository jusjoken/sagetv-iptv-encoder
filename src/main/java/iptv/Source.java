package iptv;

/**
 * One IPTV source: an M3U playlist, or an XMLTV guide plus a stream URL template, with the first
 * channel number for channels that carry no tvg-chno. Source 1 keeps guide ids as published; later
 * sources prefix theirs with "<n>:" so identical ids from different providers cannot collide.
 */
public final class Source {
  public final int index;
  public final String m3u;
  public final String xmltv;
  public final String urlTemplate;
  public final int firstChannel;

  public Source(int index, String m3u, String xmltv, String urlTemplate, int firstChannel) {
    this.index = index;
    this.m3u = m3u == null ? "" : m3u.trim();
    this.xmltv = xmltv == null ? "" : xmltv.trim();
    this.urlTemplate = urlTemplate == null ? "" : urlTemplate.trim();
    this.firstChannel = Math.max(1, firstChannel);
  }

  public boolean configured() {
    return !m3u.isEmpty() || (!xmltv.isEmpty() && !urlTemplate.isEmpty());
  }

  /** Lineup id for a guide id of this source. */
  String lineupId(String guideId) {
    return index <= 1 ? guideId : index + ":" + guideId;
  }

  @Override
  public String toString() {
    return "source " + index + (m3u.isEmpty() ? " xmltv=" + xmltv : " m3u=" + m3u);
  }
}
