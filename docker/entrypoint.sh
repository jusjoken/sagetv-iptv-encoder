#!/bin/sh
# Builds the command line from environment variables; explicit arguments are used verbatim.
set -e
if [ "$#" -gt 0 ]; then
  exec java -jar /app/sagetv-iptv-encoder.jar "$@"
fi
set -- --bind "${BIND:-0.0.0.0}" --ports "${PORTS:-9010,9011}" --http-port "${HTTP_PORT:-9080}" \
  --recording-dir "${RECORDING_DIR:-/var/tv}" --state-dir "${STATE_DIR:-/state}" \
  --first-channel "${FIRST_CHANNEL:-1}" --max-height "${MAX_HEIGHT:-1080}" --audio "${AUDIO:-copy}" \
  --refresh-hours "${REFRESH_HOURS:-6}"
[ -n "$M3U" ] && set -- "$@" --m3u "$M3U"
[ -n "$XMLTV" ] && set -- "$@" --xmltv "$XMLTV"
[ -n "$URL_TEMPLATE" ] && set -- "$@" --url-template "$URL_TEMPLATE"
# Further sources: M3U_2 / XMLTV_2 / URL_TEMPLATE_2 / FIRST_CHANNEL_2 ... up to 9.
for n in 2 3 4 5 6 7 8 9; do
  m=$(printenv "M3U_$n" || true); x=$(printenv "XMLTV_$n" || true)
  t=$(printenv "URL_TEMPLATE_$n" || true); f=$(printenv "FIRST_CHANNEL_$n" || true)
  [ -n "$m" ] && set -- "$@" "--m3u-$n" "$m"
  [ -n "$x" ] && set -- "$@" "--xmltv-$n" "$x"
  [ -n "$t" ] && set -- "$@" "--url-template-$n" "$t"
  [ -n "$f" ] && set -- "$@" "--first-channel-$n" "$f"
done
[ -n "$USER_AGENT" ] && set -- "$@" --user-agent "$USER_AGENT"
if [ -n "$MAPPINGS" ]; then
  old_ifs=$IFS; IFS=';'
  for m in $MAPPINGS; do [ -n "$m" ] && set -- "$@" --map "$m"; done
  IFS=$old_ifs
fi
exec java -jar /app/sagetv-iptv-encoder.jar "$@"
