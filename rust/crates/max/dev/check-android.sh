#!/usr/bin/env bash
# Installs the APK on the connected device, opens each main screen, takes pictures and fails if the app stopped.
# Usage: dev/check-android.sh FOLDER   (holds the APK, and gets the pictures)
set -euo pipefail
dist=$1
app=com.nuviomax.tv
adb install -r "$dist"/*.apk
adb logcat -c
adb shell am start -W -n $app/.MainActivity
sleep 12
for step in home:KEYCODE_DPAD_LEFT search:KEYCODE_DPAD_DOWN open:KEYCODE_DPAD_CENTER; do
  adb exec-out screencap -p >"$dist/tv-before-${step%%:*}.png"
  adb shell input keyevent "${step##*:}"
  sleep 3
done
adb exec-out screencap -p >"$dist/tv-end.png"
adb logcat -d >"$dist/tv-log.txt"
grep -E "FATAL|panicked|AndroidRuntime: |nuvio" "$dist/tv-log.txt" | tail -20 || true
# Small copies in the log, for looking without downloading.
for picture in "$dist"/tv-*.png; do
  convert "$picture" -resize 800x -quality 45 /tmp/small.jpg && echo "PICTURE $(basename "$picture") $(base64 -w0 /tmp/small.jpg)" || true
done
adb shell pidof $app
