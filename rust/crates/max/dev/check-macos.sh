#!/usr/bin/env bash
# Starts the packed Mac app, takes a picture and fails if it stopped. Usage: dev/check-macos.sh DMG FOLDER
set -euo pipefail
hdiutil attach -quiet -nobrowse -mountpoint /tmp/nuvio-max "$1"
app="/tmp/nuvio-max/NUVIO MAX.app"
mkdir -p /tmp/nuvio-home
# The player's library has to load with everything it needs from inside the app.
python3 -c 'import ctypes, sys; print("mpv", hex(ctypes.CDLL(sys.argv[1]).mpv_client_api_version()))' "$app/Contents/Frameworks/libmpv.2.dylib"
NUVIO_MAX_HOME=/tmp/nuvio-home "$app/Contents/MacOS/nuvio-max" >"$2/mac-log.txt" 2>&1 &
process=$!
sleep 10
screencapture -x "$2/mac-start.png" || true
kill -0 $process || { cat "$2/mac-log.txt"; exit 1; }
kill $process
cat "$2/mac-log.txt"
hdiutil detach -quiet /tmp/nuvio-max || true
