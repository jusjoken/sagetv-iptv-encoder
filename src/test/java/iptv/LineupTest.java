package iptv;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import org.junit.Test;

public class LineupTest {
  private static final String GUIDE = "<?xml version=\"1.0\"?><tv>\n<channel id=\"abc\"><display-name>%s</display-name></channel>\n"
      + "<programme start=\"20270101000000 +0000\" channel=\"abc\"><title>%s</title></programme>\n</tv>";

  @Test
  public void mergesSourcesWithCollidingGuideIdsIntoOneLineupAndGuide() throws Exception {
    File dir = Files.createTempDirectory("lineup").toFile();
    File g1 = new File(dir, "one.xml");
    File g2 = new File(dir, "two.xml");
    Files.write(g1.toPath(), String.format(GUIDE, "One", "P-one").getBytes(StandardCharsets.UTF_8));
    Files.write(g2.toPath(), String.format(GUIDE, "Two", "P-two").getBytes(StandardCharsets.UTF_8));
    try {
      Lineup lineup = new Lineup(Arrays.asList(
          new Source(1, "", g1.getPath(), "http://one/{id}.m3u8", 1),
          new Source(2, "", g2.getPath(), "http://two/{id}.m3u8", 2001)), dir);
      lineup.refresh();

      assertEquals("", lineup.lastError());
      assertEquals(2, lineup.channels().size());
      Channel one = lineup.byNumber("1");
      Channel two = lineup.byNumber("2001");
      assertEquals("abc", one.id);
      assertEquals("http://one/abc.m3u8", one.url);
      assertEquals("2:abc", two.id);
      assertEquals("http://two/abc.m3u8", two.url);

      String epg = new String(lineup.epg(), StandardCharsets.UTF_8);
      assertEquals(1, count(epg, "<tv "));
      assertEquals(1, count(epg, "</tv>"));
      assertTrue(epg.contains("<channel id=\"abc\">"));
      assertTrue(epg.contains("<channel id=\"2:abc\">"));
      assertTrue(epg.contains("channel=\"2:abc\"><title>P-two</title>"));
      assertTrue(epg.contains("channel=\"abc\"><title>P-one</title>"));
      assertTrue(epg.contains("<display-name>2001</display-name>"));
    } finally {
      for (File f : dir.listFiles()) f.delete();
      dir.delete();
    }
  }

  @Test
  public void playlistWithoutGuideStillPublishesItsChannels() throws Exception {
    File dir = Files.createTempDirectory("lineup").toFile();
    File m3u = new File(dir, "list.m3u");
    Files.write(m3u.toPath(), ("#EXTM3U\n#EXTINF:-1 tvg-id=\"n1\" tvg-logo=\"http://l/1.png\",News One\nhttp://s/1.m3u8\n"
        + "#EXTINF:-1 tvg-id=\"n2\" tvg-chno=\"50\",Sports & More\nhttp://s/2.m3u8\n").getBytes(StandardCharsets.UTF_8));
    try {
      Lineup lineup = new Lineup(java.util.Collections.singletonList(new Source(1, m3u.getPath(), "", "", 1)), dir);
      lineup.refresh();
      assertEquals(2, lineup.channels().size());
      String epg = new String(lineup.epg(), StandardCharsets.UTF_8);
      assertTrue(epg.contains("<channel id=\"n1\">"));
      assertTrue(epg.contains("<display-name>50</display-name>"));
      assertTrue(epg.contains("Sports &amp; More"));
      assertTrue(epg.contains("<icon src=\"http://l/1.png\"/>"));
      assertFalse(epg.contains("<programme"));
      assertTrue(epg.trim().endsWith("</tv>"));
    } finally {
      for (File f : dir.listFiles()) f.delete();
      dir.delete();
    }
  }

  @Test
  public void failingSourceKeepsTheOthersOnAir() throws Exception {
    File dir = Files.createTempDirectory("lineup").toFile();
    File g1 = new File(dir, "one.xml");
    Files.write(g1.toPath(), String.format(GUIDE, "One", "P-one").getBytes(StandardCharsets.UTF_8));
    try {
      Lineup lineup = new Lineup(Arrays.asList(
          new Source(1, "", g1.getPath(), "http://one/{id}.m3u8", 1),
          new Source(2, "", new File(dir, "missing.xml").getPath(), "http://two/{id}.m3u8", 2001)), dir);
      lineup.refresh();
      assertEquals(1, lineup.channels().size());
      assertTrue(lineup.lastError(), lineup.lastError().contains("source 2"));
    } finally {
      for (File f : dir.listFiles()) f.delete();
      dir.delete();
    }
  }

  private static int count(String s, String needle) {
    int n = 0;
    for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + 1)) n++;
    return n;
  }
}
