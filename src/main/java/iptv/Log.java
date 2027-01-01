package iptv;

import java.text.SimpleDateFormat;
import java.util.Date;

final class Log {
  private Log() {}

  static synchronized void info(String tag, String msg) {
    System.out.println(stamp() + " [" + tag + "] " + msg);
  }

  static synchronized void warn(String tag, String msg) {
    System.out.println(stamp() + " [" + tag + "] WARNING: " + msg);
  }

  private static String stamp() {
    return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
  }
}
