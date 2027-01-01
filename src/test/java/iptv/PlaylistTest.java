package iptv;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class PlaylistTest {
  @Test
  public void parsesExtinfAttributesAndTemplates() {
    String m3u = "#EXTM3U\n#EXTINF:-1 tvg-id=\"abc\" tvg-chno=\"12\" tvg-logo=\"http://x/l.png\" group-title=\"News\",CNN Lite\nhttp://x/a.m3u8\n"
        + "#EXTINF:-1 tvg-name=\"Plain\",Plain Name\nhttp://x/b.m3u8\n#EXTVLCOPT:x\n";
    List<Channel> ch = Playlist.parseM3u(m3u);
    assertEquals(2, ch.size());
    assertEquals(12, ch.get(0).number);
    assertEquals("abc", ch.get(0).id);
    assertEquals("CNN Lite", ch.get(0).name);
    assertEquals("News", ch.get(0).group);
    assertEquals(0, ch.get(1).number);
    assertEquals("Plain", ch.get(1).id);
    String xml = "<tv><channel id=\"c1\"><display-name>One &amp; Only</display-name><icon src=\"http://i/1.png\"/></channel><channel id=\"c2\"><display-name>Two</display-name></channel></tv>";
    List<Channel> fromXml = Playlist.fromXmltv(xml, "https://jmp2.uk/plu-{id}.m3u8");
    assertEquals(2, fromXml.size());
    assertEquals("One & Only", fromXml.get(0).name);
    assertEquals("https://jmp2.uk/plu-c1.m3u8", fromXml.get(0).url);
    assertEquals("http://i/1.png", fromXml.get(0).logo);
  }

  @Test
  public void channelNumbersAreStableAcrossReorders() throws Exception {
    File dir = Files.createTempDirectory("iptv-numbers").toFile();
    File f = new File(dir, "channels.properties");
    try {
      ChannelNumbers n = new ChannelNumbers(f, 100);
      List<Channel> first = n.assign(Arrays.asList(ch("a", 0), ch("b", 0), ch("c", 7)));
      assertEquals(100, first.get(0).number);
      assertEquals(101, first.get(1).number);
      assertEquals(7, first.get(2).number);
      ChannelNumbers again = new ChannelNumbers(f, 100);
      List<Channel> second = again.assign(Arrays.asList(ch("b", 0), ch("d", 0), ch("a", 0)));
      assertEquals(101, second.get(0).number);
      assertEquals(102, second.get(1).number);
      assertEquals(100, second.get(2).number);
    } finally {
      f.delete();
      dir.delete();
    }
  }

  @Test
  public void rewritesGuideWithNumbersAndDropsUnknownChannels() {
    String xml = "<?xml version=\"1.0\"?><tv generator-info-name=\"t\">\n<channel id=\"k\"><display-name>Kept</display-name></channel>\n<channel id=\"x\"><display-name>Gone</display-name></channel>\n"
        + "<programme start=\"20270101000000 +0000\" channel=\"k\"><title>P1</title></programme>\n<programme start=\"20270101000000 +0000\" channel=\"x\"><title>P2</title></programme>\n</tv>";
    Map<String, Channel> byId = new LinkedHashMap<>();
    byId.put("k", new Channel(42, "k", "Kept", "u", "", ""));
    String out = Xmltv.rewrite(xml, byId);
    assertTrue(out.contains("<channel id=\"k\">"));
    assertTrue(out.contains("<display-name>42</display-name>"));
    assertTrue(out.indexOf("<display-name>42</display-name>") < out.indexOf("<display-name>Kept</display-name>"));
    assertFalse(out.contains("Gone"));
    assertTrue(out.contains("<title>P1</title>"));
    assertFalse(out.contains("<title>P2</title>"));
    assertTrue(out.trim().endsWith("</tv>"));
  }

  @Test
  public void dropsProgrammesThatEndedBeforeTheCutoff() {
    String xml = "<tv><channel id=\"k\"><display-name>K</display-name></channel>\n"
        + "<programme start=\"20270101000000 +0000\" stop=\"20270101003000 +0000\" channel=\"k\"><title>Old</title></programme>\n"
        + "<programme start=\"20270101003000 +0000\" stop=\"20270101010000 +0000\" channel=\"k\"><title>Now</title></programme>\n"
        + "<programme start=\"20270101010000 -0500\" stop=\"20270101013000 -0500\" channel=\"k\"><title>Later</title></programme>\n</tv>";
    Map<String, Channel> byId = new LinkedHashMap<>();
    byId.put("k", new Channel(1, "k", "K", "u", "", ""));
    long cutoff = Xmltv.stopTime("stop=\"20270101004500 +0000\"");
    StringBuilder out = new StringBuilder();
    Xmltv.append(out, xml, byId, cutoff);
    assertFalse(out.toString().contains("Old"));
    assertTrue(out.toString().contains("Now"));
    assertTrue(out.toString().contains("Later"));
    assertEquals(Xmltv.stopTime("stop=\"20270101060000 +0000\""), Xmltv.stopTime("stop=\"20270101010000 -0500\""));
  }

  @Test
  public void rejectsHtmlInsteadOfPlaylistWithAClearMessage() throws Exception {
    File f = File.createTempFile("login", ".m3u");
    try {
      Files.write(f.toPath(), "<!DOCTYPE html><html><body>Please log in</body></html>".getBytes("UTF-8"));
      try {
        Playlist.load(f.getPath(), "", "");
        fail("expected an IOException");
      } catch (java.io.IOException e) {
        assertTrue(e.getMessage(), e.getMessage().contains("not an M3U playlist"));
        assertTrue(e.getMessage(), e.getMessage().contains("HTML page"));
      }
    } finally {
      f.delete();
    }
  }

  @Test
  public void redirectLoopsAndServerErrorsAreReportedNotHung() throws Exception {
    com.sun.net.httpserver.HttpServer http = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
    http.createContext("/loop", ex -> { ex.getResponseHeaders().add("Location", "/loop"); ex.sendResponseHeaders(302, -1); ex.close(); });
    http.createContext("/down", ex -> { ex.sendResponseHeaders(503, -1); ex.close(); });
    http.start();
    String base = "http://127.0.0.1:" + http.getAddress().getPort();
    try {
      try {
        Http.fetch(base + "/loop");
        fail("expected a redirect loop error");
      } catch (java.io.IOException e) {
        assertTrue(e.getMessage(), e.getMessage().startsWith("Too many redirects"));
      }
      try {
        Playlist.load(base + "/down", "", "");
        fail("expected an HTTP error");
      } catch (java.io.IOException e) {
        assertTrue(e.getMessage(), e.getMessage().startsWith("HTTP 503"));
      }
    } finally {
      http.stop(0);
    }
  }

  private static Channel ch(String id, int n) {
    return new Channel(n, id, id, "http://u/" + id, "", "");
  }
}
