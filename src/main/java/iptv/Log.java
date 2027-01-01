package iptv;

import java.text.SimpleDateFormat;
import java.util.Date;

public final class Log {
  private Log() {}

  public static synchronized void info(String tag, String msg) {
    System.out.println(stamp() + " [" + tag + "] " + msg);
  }

  public static synchronized void warn(String tag, String msg) {
    System.out.println(stamp() + " [" + tag + "] WARNING: " + msg);
  }

  private static String stamp() {
    return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
  }
}
