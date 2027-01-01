package iptv;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.zip.GZIPInputStream;

/** Small fetch helper: http(s) URLs or local files, follows redirects across hosts, gunzips. */
public final class Http {
  static String userAgent = "Mozilla/5.0 (sagetv-iptv-encoder)";

  private Http() {}

  static boolean isUrl(String s) {
    return s.startsWith("http://") || s.startsWith("https://");
  }

  public static byte[] fetch(String source) throws IOException {
    if (!isUrl(source)) {
      byte[] data = Files.readAllBytes(new File(source).toPath());
      return source.endsWith(".gz") ? gunzip(data) : data;
    }
    String url = source;
    for (int hop = 0; hop < 8; hop++) {
      HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
      c.setInstanceFollowRedirects(false);
      c.setConnectTimeout(15000);
      c.setReadTimeout(60000);
      c.setRequestProperty("User-Agent", userAgent);
      c.setRequestProperty("Accept-Encoding", "gzip");
      int code = c.getResponseCode();
      if (code / 100 == 3) {
        String loc = c.getHeaderField("Location");
        c.disconnect();
        if (loc == null) throw new IOException("Redirect without Location from " + url);
        url = new URL(new URL(url), loc).toString();
        continue;
      }
      if (code >= 400) {
        c.disconnect();
        throw new IOException("HTTP " + code + " from " + strip(url));
      }
      try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        byte[] data = out.toByteArray();
        boolean gz = "gzip".equalsIgnoreCase(c.getContentEncoding()) || url.endsWith(".gz");
        return gz ? gunzip(data) : data;
      } finally {
        c.disconnect();
      }
    }
    throw new IOException("Too many redirects from " + strip(source));
  }

  /** Final URL after redirects (HEAD-less: uses GET but reads nothing). */
  static String resolve(String url) throws IOException {
    if (!isUrl(url)) return url;
    String current = url;
    for (int hop = 0; hop < 8; hop++) {
      HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
      c.setInstanceFollowRedirects(false);
      c.setConnectTimeout(15000);
      c.setReadTimeout(30000);
      c.setRequestProperty("User-Agent", userAgent);
      int code = c.getResponseCode();
      String loc = c.getHeaderField("Location");
      c.disconnect();
      if (code / 100 == 3 && loc != null) {
        current = new URL(new URL(current), loc).toString();
        continue;
      }
      if (code >= 400) throw new IOException("HTTP " + code + " from " + strip(current));
      return current;
    }
    throw new IOException("Too many redirects from " + strip(url));
  }

  private static byte[] gunzip(byte[] data) throws IOException {
    if (data.length < 2 || (data[0] & 0xff) != 0x1f || (data[1] & 0xff) != 0x8b) return data;
    try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(data));
         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] buf = new byte[65536];
      int n;
      while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
      return out.toByteArray();
    }
  }

  /** Hides query strings (tokens) in log output. */
  static String strip(String url) {
    int q = url.indexOf('?');
    return q > 0 ? url.substring(0, q) + "?…" : url;
  }
}
