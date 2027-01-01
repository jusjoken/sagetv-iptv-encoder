# SageTV IPTV Tuner (sagetv-iptv-encoder)

A **network encoder** for SageTV that records live IPTV/HTTP streams. SageTV treats it like any
other tuner: you assign a lineup, set favorites, and it records. No OpenDCT, no hand-edited
property files.

- Input: an **M3U playlist** (`#EXTINF` with `tvg-id`, optional `tvg-chno`), *or* an **XMLTV guide
  plus a URL template** for services that publish a guide but no playlist
  (e.g. `https://jmp2.uk/plu-{id}.m3u8` for Pluto TV).
- One tuner per listening port (default two). Channel numbers are assigned once and kept stable
  across restarts and playlist changes.
- Recording: ffmpeg copies the best HLS variant (video + audio, no subtitles) to MPEG-TS. ffmpeg
  writes to a pipe and the encoder appends to the file, so if the stream hiccups ffmpeg is
  restarted and the file keeps growing — SageTV never sees a halted recording.
- Guide: the XMLTV is rewritten so every channel's first `<display-name>` is its SageTV channel
  number and served at `http://encoder:9080/epg.xml` for the SageTV **XMLTV import plugin**.
  `/channels.m3u` and `/status` are also served; `/` shows a status page.

Status: early (0.1). Tested with Pluto TV Canada via `i.mjh.nz` guide + `jmp2.uk` redirector.

## Run

```text
java -jar sagetv-iptv-encoder.jar [options]
  --m3u <url|file>          playlist
  --xmltv <url|file>        XMLTV guide (.xml or .xml.gz); served rewritten at /epg.xml
  --url-template <tmpl>     build the playlist from the XMLTV channel ids, {id} is replaced
  --recording-dir <dir>     directory SageTV records into (required)
  --ports <p1,p2,...>       one tuner per port (default 9010,9011)
  --http-port <port>        web/EPG port (default 9080)
  --bind <address>          listen address (default 0.0.0.0)
  --map <prefix>=<dir>      rewrite SageTV-side paths (Windows/UNC prefixes OK); repeatable
  --state-dir <dir>         channel-number persistence (default ./state)
  --first-channel <n>       first number for channels without tvg-chno (default 1)
  --max-height <px>         highest HLS variant to pick (default 1080)
  --audio copy|ac3|mp2|aac  audio handling (default copy)
  --refresh-hours <h>       playlist/guide refresh interval (default 6)
  --ffmpeg <executable>     default: ffmpeg on PATH
  --user-agent <ua>
```

Example (Pluto TV Canada):

```sh
java -jar sagetv-iptv-encoder.jar --xmltv https://i.mjh.nz/PlutoTV/ca.xml.gz \
  --url-template "https://jmp2.uk/plu-{id}.m3u8" --recording-dir /var/tv --ports 9010,9011
```

Docker: `ghcr.io/jusjoken/sagetv-iptv-encoder:latest`, configured through the environment
(`M3U`, `XMLTV`, `URL_TEMPLATE`, `PORTS`, `HTTP_PORT`, `RECORDING_DIR`, `STATE_DIR`, `MAPPINGS`,
`FIRST_CHANNEL`, `MAX_HEIGHT`, `AUDIO`, `REFRESH_HOURS`, `USER_AGENT`). Mount SageTV's recording
directory at the **same container path SageTV uses** and run with `--user <PUID>:<PGID>`.
An Unraid template is in `unraid/`.

## Plugin (recommended)

The same jar is a SageTV **Standard plugin** (id `iptvtuner`). Install it from the plugin
manager (dependency: *OpenSageTV Vibe XMLTV* ≥ 3.6.0 for guide data), then Configure:

1. *Mode* **embedded** (tuners run inside SageTV on 127.0.0.1) or **remote** (an encoder
   container/jar elsewhere; set *Remote encoder host*).
2. *Playlist URL (M3U)* — or *Guide URL (XMLTV)* + *Stream URL template* for services like
   Pluto TV that publish a guide but no playlist.
3. *Number of tuners*, then **Apply settings**. The plugin loads the playlist/guide, registers the
   tuners, writes the guide provider (`iptvtuner.xmltv.properties`, guide in
   `iptvtuner-guide.xml`) and registers the XMLTV importer if none is configured.
4. Restart SageTV when *Status* says so. About a minute later the plugin assigns the "IPTV"
   lineup to its tuners; the guide imports; favorites record like on any tuner.

**Channel logos** are downloaded by the XMLTV importer (setting *Channel logos*, default on); the
first import after enabling takes a minute or two longer for large lineups.

**Multiple sources**: set *Number of sources* (1–9) and Apply; rows *Source 2: Playlist URL*,
*Source 2: Guide URL*, … appear. All sources share the tuners, one "IPTV" lineup and one guide.
Channel numbers stay stable per source (source 2 defaults to 2001+, source 3 to 3001+); guide ids
of sources after the first are prefixed (`2:<id>`) so two providers using the same id cannot clash.
Standalone/docker: `--m3u-2`, `--xmltv-2`, `--url-template-2`, `--first-channel-2` (env `M3U_2`, …).

**Remote mode** (encoder on another machine or in the docker container): the plugin still
registers the tuners (at *Remote encoder host*: first port, +1, …), fetches `epg.xml` from the
encoder's HTTP port (*Web page port*, default 9090) on Apply and every *Guide refresh* hours,
and writes the provider file, so guide and lineup work exactly as in embedded mode. Two things
must line up: the encoder must write to SageTV's recording directory **under the same path**
(mount it at that path in the container, or set `MAPPINGS=<SageTV path>=<encoder path>`), and the
tuner ports + HTTP port must be reachable from the SageTV server (firewall). Changing mode, host,
ports or tuner count on Apply retires the previously registered tuners; restart when prompted.

Upgrading the plugin: SageTV stops a plugin before replacing it, which takes embedded tuners
offline until the restart it asks for — upgrade when nothing is recording and restart right away.

ffmpeg: empty = auto-detect, preferring the OpenSageTV Vibe FFmpeg plugin's modern build, then
PATH. SageTV's own `server/ffmpeg` (2010) cannot read https and is not used. Windows: install the
Vibe FFmpeg plugin or set the path to an `ffmpeg.exe`.

## Standalone / docker setup

1. **Tuners** — with `network_encoder_discovery=false`, add each port as a network encoder in
   Setup → Video Sources (`host:9010`, `host:9011`), or add `mmc/encoders/…` property blocks
   (see the sagetv-librarian docs) while SageTV is stopped.
2. **Guide** — install the XMLTV import plugin
   ([jzhvymetal/SageTv_XMLTVImportPlugin](https://github.com/jzhvymetal/SageTv_XMLTVImportPlugin)):
   copy its jar to `JARs/`, create `xmltv_IPTV.properties` in the server folder pointing at
   `http://encoder:9080/epg.xml` with `xmltv.channel.NumberTag=display-name`, `NumberTagIndex=1`,
   `display-name.ShortNameIndex=2`, `display-name.LongNameIndex=2` (the number is the first
   display-name, the original name the second),
   set `epg/epg_import_plugin=xmltv.XMLTVImportPlugin` in `Sage.properties` (SageTV stopped),
   then choose the XMLTV lineup in the guide setup and assign it to the IPTV tuners.
3. Favorites record like on any tuner. Channel numbers stay stable; new channels get new numbers.

XMLTV import plugin 3.1 quirks found while testing (all harmless once known):
- A main `xmltv.properties` **must exist** (e.g. `configurations=xmltv_IPTV.xmltv.properties`),
  otherwise `getProviders()` fails with a NullPointerException before its log is initialised.
  Restart SageTV after adding it (the failure is cached).
- `provider.id` must be 1–999 (it becomes part of SageTV's station ids).
- The lineup can be assigned without the UI: `ConfigureInputForEPGDataLineup("<input name>", "IPTV")`
  via the sagex API; `GetLineupsForZipCodeFromEPGServer("00000")` lists the XMLTV providers.
- Re-parsing the same guide logs one NullPointerException per channel element (channel objects
  are reused with their display-name lists cleared); programmes still import.
- The importer reports an epoch-zero original air date / year 1970 for programmes without a
  date; consumers should treat dates near the epoch as unknown.

Verified 2026-12-31 with SageTV 9.2.19: Pluto TV Canada lineup of 257 channels imported, a
timed recording on channel 3 produced `MPEG2-TS[H.264 720p@30fps, AAC 48kHz Stereo]` that SageTV
parsed, Commercial Detector processed and SageTV Librarian relocated into Emby/Plex.

## Protocol

Network encoder protocol v2: `VERSION NOOP TUNE AUTOTUNE AUTOSCAN AUTOINFOSCAN START
GET_FILE_SIZE GET_SIZE STOP`. `START` carries SageTV's channel *number*, which is mapped to the
stream URL; the file path must be absolute and inside the recording directory (or a `--map`
target); an existing non-empty file is never overwritten.

## Known limitations

- Ad-stitched HLS (Pluto) produces timestamp discontinuities at ad pods and at ffmpeg restarts;
  players cope, reported durations can be off.
- No discovery/`PROPERTIES` yet (tuners are added manually), no `SWITCH`/`BUFFER`.
- Some services require accounts or tokens; use a local proxy (e.g. FastChannels, TVHeadend,
  Dispatcharr) that produces a plain M3U + XMLTV and point this encoder at it.

## License

Apache License 2.0. FFmpeg is a separate dependency and is not distributed with this project.
