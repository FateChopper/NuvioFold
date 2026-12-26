#!/usr/bin/env bash
# Starts the packed Mac app, takes a picture and fails if it stopped. Usage: dev/check-macos.sh DMG FOLDER
set -euo pipefail
hdiutil attach -quiet -nobrowse -mountpoint /tmp/nuvio-max "$1"
app="/tmp/nuvio-max/NUVIO MAX.app"
mkdir -p /tmp/nuvio-home "$2"
# The player's library has to load with everything it needs from inside the app.
python3 -c 'import ctypes, sys; print("mpv", hex(ctypes.CDLL(sys.argv[1]).mpv_client_api_version()))' "$app/Contents/Frameworks/libmpv.dylib"
python3 - "$app/Contents/Frameworks/libavfilter.dylib" <<'EOF'
import ctypes, sys
library = ctypes.CDLL(sys.argv[1])
library.avfilter_get_by_name.restype = ctypes.c_void_p
missing = [name for name in ("acompressor", "alimiter", "dynaudnorm", "aresample") if not library.avfilter_get_by_name(name.encode())]
sys.exit(f"Missing sound filters: {missing}" if missing else 0)
EOF
echo '{"settings":{"night_mode":true,"even_volume":true}}' >/tmp/nuvio-home/nuvio-max.json
python3 "$(dirname "$0")/serve.py" >/dev/null 2>&1 &
server=$!
curl -sSf -o /dev/null --retry 20 --retry-delay 1 --retry-connrefused http://127.0.0.1:7010/sample.mp4
# The picture has stayed black on some starts and not on others, so the app is started a few times.
# mpv notes in its log each time the window has stopped asking for frames.
for try in 1 2 3 4 5; do
  log="$2/mac-player-$try.log"
  NUVIO_MAX_SMALL=1 NUVIO_MAX_HOME=/tmp/nuvio-home NUVIO_MAX_PLAYER_LOG="$log" \
    "$app/Contents/MacOS/nuvio-max" http://127.0.0.1:7010/sample.mp4 >"$2/mac-log-$try.txt" 2>&1 &
  process=$!
  # These machines draw slowly, so the picture is taken a while after the first frame.
  # The Intel ones have no graphics card at all.
  for _ in $(seq 150); do
    if grep -q 'first video frame' "$log" 2>/dev/null || ! kill -0 $process 2>/dev/null; then break; fi
    sleep 1
  done
  sleep 5
  screencapture -x "$2/mac-$try.png" || true
  # Once more, to tell a slow window from one that never leaves its loading screen.
  if [ "$try" = 1 ]; then sleep 7; screencapture -x "$2/mac-1-later.png" || true; fi
  [ -f "$log" ] || { echo "START $try: the player never started"; cat "$2/mac-log-$try.txt"; exit 1; }
  stuck=$(grep -c 'not being called or stuck' "$log" || true)
  echo "START $try: the window stopped drawing $stuck times"
  # What the app is busy with while it isn't drawing.
  if [ "$stuck" -gt 0 ]; then
    sample $process 2 -mayDie -file "$2/mac-sample-$try.txt" >/dev/null 2>&1 || true
    sed -n '/Call graph/,/Total number/p' "$2/mac-sample-$try.txt" | head -45 | cut -c1-170 || true
  fi
  kill -0 $process || { cat "$2/mac-log-$try.txt"; exit 1; }
  kill $process
  wait $process 2>/dev/null || true
  cat "$2/mac-log-$try.txt"
  # A small copy in the log, for looking without downloading.
  sips -Z 700 -s format jpeg -s formatOptions 40 "$2/mac-$try.png" --out /tmp/small.jpg >/dev/null && echo "PICTURE $(base64 -i /tmp/small.jpg | tr -d '\n')"
  grep -E 'VO:|\[e\]|first video frame|or stuck' "$log" | head -12 || tail -20 "$log"
  grep -q 'first video frame' "$log"
  if grep -iE 'lavfi.*(fail|not found|error)|filter.*failed' "$log"; then echo "START $try: the sound filters don't work"; exit 1; fi
done
# A page of a site, in the web view of macOS.
NUVIO_MAX_SMALL=1 NUVIO_MAX_HOME=/tmp/nuvio-home "$app/Contents/MacOS/nuvio-max" https://www.youtube.com/@YouTube >"$2/mac-site-log.txt" 2>&1 &
process=$!
sleep 45
screencapture -x "$2/mac-site.png" || true
cat "$2/mac-site-log.txt"
sips -Z 800 -s format jpeg -s formatOptions 40 "$2/mac-site.png" --out /tmp/small.jpg >/dev/null && echo "PICTURE $(base64 -i /tmp/small.jpg | tr -d '\n')"
kill -0 $process
kill $process
if grep "The page doesn't open" "$2/mac-site-log.txt"; then exit 1; fi
kill $server
hdiutil detach -quiet /tmp/nuvio-max || true
