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

## Done in v0.2 so far (2027-01-01)
- Stall watchdog (default 20 s); observed healing a real Pluto stall in 2 s inside one file.
- Plugin `iptvtuner` 0.1.3: embedded/remote modes, Configure UI, tuner self-registration,
  provider file + `xmltv.properties`, EPG importer registration, automatic lineup assignment
  (verified: install → Apply → restart → tuners + lineup + guide, no manual steps), ffmpeg
  detection validated for https (Vibe FFmpeg plugin's ffmpeg 9 preferred; SageTV's own 2010
  `server/ffmpeg` cannot read https).
- OpenSageTV Vibe XMLTV 3.6.0 installed from its release manifest; imports the plugin's guide
  with `success=true` and none of the legacy importer's NullPointerExceptions. Declared as a
  plugin dependency. Its status reported "Existing XMLTV registration preserved".

- Windows (SageTV 9.2.19 on Win10, 2027-01-01): same three-step flow worked unchanged —
  install via dev manifest, Apply (found the Vibe FFmpeg plugin's `ffmpeg.real.exe`, wrote the
  provider file with escaped paths), graceful `Exit()` + interactive scheduled-task start,
  `devices detected=[IPTV Tuner 1 on 127.0.0.1:9010, …]`, lineup assigned, guide imported
  (`success=true`), a Pluto recording landed in `C:\Users\…\Videos\SageTV`.

- Multiple sources (0.1.4): `Source` list, shared channel-number file, merged guide with
  prefixed ids for sources ≥ 2, per-source failure isolation; CLI/env suffixes `-2`…`-9` / `_2`…`_9`;
  Configure UI grows per-source rows from *Number of sources*.
- Tuner retirement (0.1.4): the plugin remembers what it registered and removes entries that no
  longer match (mode/host/port/count changes).
- Packaging: fixed `iptvtuner.jar` inside the package (SageTV cannot delete an in-use jar; a lost
  "delete on restart" left two versions in `JARs/` with the older one winning).

- Guide drift (0.1.8): three relocated Pluto recordings later showed a *different episode* in
  SageTV than the one recorded (file/NFO said "The Three Amigos", SageTV now says "Winter Has
  Come"). Looping IPTV channels drift between guide generations and an XMLTV re-import rewrites
  past slots, recorded ones included. The rewritten guide now drops programmes that ended more
  than 10 min ago, so re-imports cannot touch history; SD-sourced airings were never affected.
  Librarian does not rename after the fact — if SageTV's episode changes later, the file keeps
  the name it had when it was filed.

## v0.2 — remaining
1. Playback check of H.264/AAC TS on the SageTV clients in use (Placeshifter/MiniClient/Vibe web).
   First finding (Vibe web client, 2027-01-01): a file with in-file ffmpeg restarts failed on seek —
   every restarted ffmpeg re-based its timestamps to 0, so the file had backward PTS jumps of up to
   −328 s (`illegal reordering_of_pic_nums_idc`, exit 69 after seeking into the splice). Fixed in
   0.1.7: restarts pass `-output_ts_offset <elapsed wall-clock>` + `+initial_discontinuity`, so
   timestamps stay monotonic and a stall becomes a forward gap. Files recorded before 0.1.7 that
   contain a restart keep the flaw. Clean single-run files and multi-part recordings played fine.
2. ~~Remote mode end-to-end test~~ done 2027-01-01: plugin in *remote* mode against the docker
   encoder on Unraid (same `/sagetest/recordings` path on both sides, guide fetched from port
   9090, tuners registered as `IPTV Tuner n on 192.168.0.30:901n`, lineup auto-assigned, Pluto
   recording via START over the LAN, sizes match SageTV's view). Findings: (a) SageTV restarts
   a recording as a new segment after ~75 s without file growth — with a pre-watchdog encoder a
   25-min Pluto show became 8 segments; with the watchdog the stall is healed in-file within
   ~21 s; (b) `docker start` keeps a container's original image — recreate the container after
   pulling to actually upgrade; (c) if the "IPTV" data source already exists SageTV does not
   kick an EPG update on lineup assignment; not needed for recording, but new channels only
   show up at the next scheduled/forced EPG update.
3. ~~Channel logos~~ done (0.1.10): *Channel logos* setting (default on) → `sagetv.channel.IconDownload`.
   Measured on sagetv-test: 986 channels, 922 logos (12 MB) fetched during one import that took
   1:46 instead of ~20 s; later imports only fetch new ones. Logos show in the guide grid.
   Seen while checking: undated programmes get an epoch original-air-date ("(1970)") from the
   importer — cosmetic, importer-side.
4. ~~Multiple sources with number blocks~~ done (0.1.5/0.1.6) and verified on sagetv-test:
   Pluto CA (source 1, 247 ch) + Roku Channel `all.xml.gz` (source 2, 742 ch, `2001+`), 989
   channels / 75k programmes in one guide; *Refresh guide* forces SageTV's import (PRIORITY
   EXPANSION within 1 s, ~20 s import); Pluto and Roku recorded at the same time on the two
   tuners. A Roku channel the redirector does not carry (HTTP 404 at tune) ended as 0 bytes after
   back-off retries and SageTV deleted the empty file itself. M3U-only sources (0.1.10): the
   guide gets channel-only entries (number, name, logo) so SageTV learns the channels; unit-tested,
   no live M3U-only provider at hand.
5. ffmpeg discovery: configured path → SageTV's own `server/ffmpeg` → Vibe FFmpeg plugin → PATH;
   AAC-in-TS playback check on SageTV clients, AC3 option if needed.
6. Firewall note for remote mode (Windows embedded mode verified).
7. **Unreliable-source hardening** (user request): users will paste anything, so drive the encoder
   with a deliberately "sketchy" source (a small local HTTP proxy/fixture that misbehaves on
   demand) and make every failure land as a clear *Status* message, a log line and a retry —
   never a hung tuner, a zero-byte recording that SageTV thinks succeeded, or a crashed plugin.
   Cases to cover, on Apply and during a recording:
   - Playlist/guide: 404/403/5xx, HTML login page instead of M3U/XML, wrong gzip, truncated
     download, very slow (seconds per KB), redirect loops, self-signed/invalid TLS, gigantic
     playlists (10k+ channels), duplicate/missing `tvg-id`, non-UTF-8, CRLF, BOM.
   - Streams: 404 at tune time, 403 after N minutes (expired token), stall mid-stream, HLS
     variant list with no audio, frequent discontinuities, audio-only, wrong codec for `copy`,
     server closing the connection every 30 s, DNS failure, IPv6-only host.
   - What SageTV can and cannot do (from `NetworkCaptureDevice`/`Seeker` source): the START
     reply is **ignored**, so a tuner cannot fail a recording fast; SageTV judges only file
     growth, and after `seeker/duration_for_halt_detection` (60 s) it stops, rolls the dead
     segment away and re-STARTs the **same** device, posting an "Encoder halt" system message.
     It never fails over to another tuner for a halt. Dead segments are deleted (verified).
   - Done (0.1.9): HTTP 401/403/404/410 on the stream = `Unavailable` → ffmpeg is not started,
     three attempts with back-off, then the request is abandoned (SageTV re-STARTs anyway);
     *Tuner status* shows the reason next to a 0 MB recording. Earlier: HTML/empty responses in
     place of playlists/guides give clear errors; Status shows source load errors; a failing
     source keeps its last good channels; watchdog + back-off verified against real Pluto stalls.
   - Also covered: redirect loops ("Too many redirects") and 5xx on fetch are reported, not hung
     (unit-tested against a local HTTP fixture); audio-only entries (radio) record audio instead
     of failing the stream map (video map is optional); token expiry mid-stream re-resolves the
     playlist URL on every restart. Still to exercise: slow/truncated downloads, invalid TLS,
     connection closed every 30 s, wrong codec for `copy`.
8. Release workflow (zip + SageTVPlugins manifest + MD5), docs, OpenSageTV plugin repository
   submission.

## Later
- UDP discovery / `PROPERTIES` (optional once self-registration exists), `AUTOINFOSCAN`
  channel list, per-channel overrides (hide/rename/renumber), EPG-less conveniences.
