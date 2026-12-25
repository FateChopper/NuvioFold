#!/usr/bin/env bash
# Starts the packed Mac app, takes a picture and fails if it stopped. Usage: dev/check-macos.sh DMG FOLDER
set -euo pipefail
hdiutil attach -quiet -nobrowse -mountpoint /tmp/nuvio-max "$1"
app="/tmp/nuvio-max/NUVIO MAX.app"
mkdir -p /tmp/nuvio-home "$2"
# The player's library has to load with everything it needs from inside the app.
python3 -c 'import ctypes, sys; print("mpv", hex(ctypes.CDLL(sys.argv[1]).mpv_client_api_version()))' "$app/Contents/Frameworks/libmpv.dylib"
python3 "$(dirname "$0")/serve.py" >/dev/null 2>&1 &
server=$!
curl -sSf -o /dev/null --retry 20 --retry-delay 1 --retry-connrefused http://127.0.0.1:7010/sample.mp4
NUVIO_MAX_HOME=/tmp/nuvio-home NUVIO_MAX_PLAYER_LOG="$2/mac-player.log" \
  "$app/Contents/MacOS/nuvio-max" http://127.0.0.1:7010/sample.mp4 >"$2/mac-log.txt" 2>&1 &
process=$!
# These machines draw slowly, so the picture is taken a while after the first frame.
for _ in $(seq 40); do
  if grep -q 'first video frame' "$2/mac-player.log" 2>/dev/null || ! kill -0 $process 2>/dev/null; then break; fi
  sleep 1
done
sleep 5
screencapture -x "$2/mac-start.png" || true
# What the app is busy with, and a second picture to see whether it still moves.
sample $process 3 -mayDie -file "$2/mac-sample.txt" >/dev/null 2>&1 || true
screencapture -x "$2/mac-later.png" || true
kill -0 $process || { cat "$2/mac-log.txt"; exit 1; }
kill $process $server
cat "$2/mac-log.txt"
# A small copy in the log, for looking without downloading.
for picture in start later; do
  sips -Z 1000 -s format jpeg -s formatOptions 45 "$2/mac-$picture.png" --out /tmp/small.jpg >/dev/null && echo "PICTURE $(base64 -i /tmp/small.jpg | tr -d '\n')"
done
sed -n '/Call graph/,/Total number/p' "$2/mac-sample.txt" | head -90 | cut -c1-170 || true
tail -15 "$2/mac-player.log"
hdiutil detach -quiet /tmp/nuvio-max || true
grep -E 'VO:|\[e\]|first video frame' "$2/mac-player.log" | head -20 || tail -20 "$2/mac-player.log"
grep -q 'first video frame' "$2/mac-player.log"
