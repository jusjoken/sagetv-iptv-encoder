package iptv;

/** One live channel: SageTV channel number, guide id and stream URL. */
public final class Channel {
  public final int number;
  public final String id;
  public final String name;
  final String url;
  final String logo;
  final String group;

  Channel(int number, String id, String name, String url, String logo, String group) {
    this.number = number;
    this.id = id;
    this.name = name;
    this.url = url;
    this.logo = logo == null ? "" : logo;
    this.group = group == null ? "" : group;
  }

  Channel withNumber(int n) {
    return new Channel(n, id, name, url, logo, group);
  }

  Channel withId(String newId) {
    return new Channel(number, newId, name, url, logo, group);
  }

  @Override
  public String toString() {
    return number + " " + name + " (" + id + ")";
  }
}
