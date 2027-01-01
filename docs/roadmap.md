# Roadmap

## Goal
A SageTV user installs one plugin, pastes a playlist URL, restarts once, and has working IPTV
tuners with guide data. Windows and Linux, with or without docker, no property-file editing.

## Architecture
- **Encoder core** (this jar): network-encoder protocol tuners, M3U/XMLTV lineup, stable channel
  numbers, ffmpeg pipe recorder with restart + stall watchdog, guide rewrite, optional status
  HTTP page (JDK built-in server, no Jetty).
- **Modes**
  - *Embedded* (default): a SageTV Standard plugin starts the core inside the server JVM, tuners
    listen on 127.0.0.1; same filesystem view as SageTV, so no path mapping; works on Windows.
  - *Remote*: the core runs standalone (`java -jar`, docker image, Unraid template) on another
    host; the plugin only registers tuners pointing at host:port, pulls `/epg.xml`, writes the
    provider file and assigns the lineup. Path mapping (`--map`) applies as today.
- **Guide**: the plugin writes a provider file for the XMLTV importer (target dependency:
  [opensagetv-vibe-Xmltv-Plugin](https://github.com/opensagetv-vibe/opensagetv-vibe-Xmltv-Plugin),
  legacy `XMLTVImportPlugin` 3.1 also works) and assigns the lineup to its tuners with
  `ConfigureInputForEPGDataLineup`. Refresh every N hours.
- **UI**: plugin Configure screen for all required settings + read-only status; the HTTP page
  is optional diagnostics.
- **Sources**: several sources merge into one lineup with per-source channel-number blocks
  (1–999, 1001–1999, …). Services needing logins are fronted by a proxy that emits plain
  M3U + XMLTV (FastChannels, Dispatcharr, TVHeadend).

## Done (0.1.0)
- Core, docker image, Unraid template; verified: Pluto TV CA guide into SageTV 9.2.19,
  favorites recorded on two tuners, output parsed by SageTV, processed by comskip and Librarian.

## v0.2 — usable by others
1. Recorder stall watchdog (restart ffmpeg after N s without data, before SageTV's 60 s halt
   detector fires). Observed: one Pluto stall split a recording into two segments.
2. Plugin wrapper: settings, self-registration of tuners (embedded 127.0.0.1 / remote host),
   provider file, lineup assignment, restart prompt, status fields; `main()` kept.
3. Vibe XMLTV plugin as dependency; verify import and logos on the test server.
4. Multiple sources with number blocks; M3U-only (no guide) mode.
5. ffmpeg discovery: configured path → SageTV's own `server/ffmpeg` → Vibe FFmpeg plugin → PATH;
   AAC-in-TS playback check on SageTV clients, AC3 option if needed.
6. Windows install test; firewall note for remote mode.
7. Release workflow (zip + SageTVPlugins manifest + MD5), docs, OpenSageTV plugin repository
   submission.

## Later
- UDP discovery / `PROPERTIES` (optional once self-registration exists), `AUTOINFOSCAN`
  channel list, per-channel overrides (hide/rename/renumber), EPG-less conveniences.
