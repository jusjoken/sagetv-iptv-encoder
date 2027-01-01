package iptv;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Serves the rewritten guide (/epg.xml), the numbered playlist (/channels.m3u) and status. */
final class Web {
  private final HttpServer server;
  private final Lineup lineup;
  private final List<Tuner> tuners;

  Web(String bind, int port, Lineup lineup, List<Tuner> tuners) throws IOException {
    this.lineup = lineup;
    this.tuners = tuners;
    server = HttpServer.create(new InetSocketAddress(bind, port), 8);
    server.createContext("/epg.xml", ex -> send(ex, "application/xml; charset=utf-8", lineup.epg()));
    server.createContext("/channels.m3u", ex -> send(ex, "audio/x-mpegurl; charset=utf-8", lineup.m3u().getBytes(StandardCharsets.UTF_8)));
    server.createContext("/status", ex -> send(ex, "application/json; charset=utf-8", status().getBytes(StandardCharsets.UTF_8)));
    server.createContext("/refresh", ex -> {
      lineup.refresh();
      send(ex, "text/plain; charset=utf-8", "refreshed\n".getBytes(StandardCharsets.UTF_8));
    });
    server.createContext("/", ex -> send(ex, "text/html; charset=utf-8", html().getBytes(StandardCharsets.UTF_8)));
  }

  void start() { server.start(); }
  void stop() { server.stop(0); }
  int port() { return server.getAddress().getPort(); }

  private static void send(HttpExchange ex, String type, byte[] body) throws IOException {
    ex.getResponseHeaders().set("Content-Type", type);
    ex.sendResponseHeaders(200, body.length);
    try (OutputStream os = ex.getResponseBody()) {
      os.write(body);
    }
  }

  private String status() {
    StringBuilder sb = new StringBuilder("{\"channels\":").append(lineup.channels().size());
    sb.append(",\"epgBytes\":").append(lineup.epg().length).append(",\"epgTime\":").append(lineup.epgTime());
    sb.append(",\"lastError\":\"").append(json(lineup.lastError())).append("\",\"tuners\":[");
    for (int i = 0; i < tuners.size(); i++) {
      Tuner t = tuners.get(i);
      Recorder r = t.current();
      if (i > 0) sb.append(',');
      sb.append("{\"port\":").append(t.port()).append(",\"recording\":").append(r != null);
      if (r != null) {
        sb.append(",\"channel\":").append(r.channel().number).append(",\"name\":\"").append(json(r.channel().name)).append('"');
        sb.append(",\"file\":\"").append(json(r.output().toString())).append("\",\"bytes\":").append(r.size());
        sb.append(",\"restarts\":").append(r.restarts()).append(",\"stalls\":").append(r.stalls()).append(",\"lastError\":\"").append(json(r.lastError())).append('"');
      }
      sb.append('}');
    }
    return sb.append("]}").toString();
  }

  private String html() {
    StringBuilder sb = new StringBuilder("<!doctype html><html><head><meta charset=utf-8><title>sagetv-iptv-encoder</title>");
    sb.append("<style>body{font-family:sans-serif;margin:2em}table{border-collapse:collapse}td,th{border:1px solid #ccc;padding:4px 8px;text-align:left}</style></head><body>");
    sb.append("<h1>sagetv-iptv-encoder</h1><p><a href=epg.xml>epg.xml</a> · <a href=channels.m3u>channels.m3u</a> · <a href=status>status</a> · <a href=refresh>refresh</a></p>");
    sb.append("<h2>Tuners</h2><table><tr><th>Port</th><th>State</th></tr>");
    for (Tuner t : tuners) {
      Recorder r = t.current();
      sb.append("<tr><td>").append(t.port()).append("</td><td>");
      sb.append(r == null ? "idle" : "recording " + Playlist.escape(r.channel().toString()) + " → " + Playlist.escape(r.output().getName()) + " (" + r.size() / 1048576 + " MB, restarts " + r.restarts() + ")");
      sb.append("</td></tr>");
    }
    sb.append("</table><h2>Channels (").append(lineup.channels().size()).append(")</h2>");
    if (!lineup.lastError().isEmpty()) sb.append("<p style=color:red>").append(Playlist.escape(lineup.lastError())).append("</p>");
    sb.append("<table><tr><th>#</th><th>Name</th><th>Guide id</th><th>Group</th></tr>");
    for (Channel c : lineup.channels()) {
      sb.append("<tr><td>").append(c.number).append("</td><td>").append(Playlist.escape(c.name)).append("</td><td>")
          .append(Playlist.escape(c.id)).append("</td><td>").append(Playlist.escape(c.group)).append("</td></tr>");
    }
    return sb.append("</table></body></html>").toString();
  }

  private static String json(String s) {
    StringBuilder sb = new StringBuilder();
    for (char c : s.toCharArray()) {
      if (c == '"' || c == '\\') sb.append('\\').append(c);
      else if (c < 0x20) sb.append(' ');
      else sb.append(c);
    }
    return sb.toString();
  }
}
