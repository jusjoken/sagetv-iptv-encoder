package iptv;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Keeps channel numbers stable across restarts and playlist reorders: guide id -> number,
 * persisted as a properties file. Explicit tvg-chno values win; new channels get the next free number.
 */
final class ChannelNumbers {
  private final File file;
  private final Properties map = new Properties();
  private final int first;

  ChannelNumbers(File file, int first) {
    this.file = file;
    this.first = first;
    if (file.isFile()) {
      try (InputStream in = new FileInputStream(file)) {
        map.load(in);
      } catch (IOException e) {
        Log.warn("channels", "could not read " + file + ": " + e);
      }
    }
  }

  synchronized List<Channel> assign(List<Channel> channels) {
    return assign(channels, first);
  }

  /** Numbers the channels, handing out unused numbers from {@code first} upwards; the file is shared by all sources. */
  synchronized List<Channel> assign(List<Channel> channels, int first) {
    Set<Integer> used = new HashSet<>();
    for (String k : map.stringPropertyNames()) used.add(Integer.parseInt(map.getProperty(k)));
    for (Channel c : channels) if (c.number > 0) used.add(c.number);
    List<Channel> out = new ArrayList<>();
    int next = first;
    boolean changed = false;
    for (Channel c : channels) {
      int n = c.number;
      if (n <= 0 && map.containsKey(c.id)) n = Integer.parseInt(map.getProperty(c.id));
      if (n <= 0) {
        while (used.contains(next)) next++;
        n = next;
        used.add(n);
      }
      if (!String.valueOf(n).equals(map.getProperty(c.id))) {
        map.setProperty(c.id, String.valueOf(n));
        changed = true;
      }
      out.add(c.withNumber(n));
    }
    if (changed) save();
    return out;
  }

  private void save() {
    File dir = file.getParentFile();
    if (dir != null && !dir.isDirectory() && !dir.mkdirs()) Log.warn("channels", "cannot create " + dir);
    try (OutputStream out = new FileOutputStream(file)) {
      map.store(out, "sagetv-iptv-encoder channel numbers (guide id = SageTV channel number)");
    } catch (IOException e) {
      Log.warn("channels", "could not write " + file + ": " + e);
    }
  }
}
