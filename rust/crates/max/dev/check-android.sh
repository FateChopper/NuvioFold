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
# The two screens of their own that only the app opens, so that takes a device where the shell may do so.
if adb root && adb wait-for-device; then
  python3 "$(dirname "$0")/serve.py" >/dev/null 2>&1 &
  server=$!
  sleep 3
  show() {
    adb shell "am start -n $app/.$2 --es request '$3'"
    sleep "$4"
    adb exec-out screencap -p >"$dist/tv-$1.png"
  }
  tile='"now":"","headers":{},"url":"http://10.0.2.2:7010/sample.mp4"'
  show wall WallActivity "{\"tiles\":[{\"name\":\"One\",$tile},{\"name\":\"Two\",$tile},{\"name\":\"Three\",$tile}]}" 12
  adb shell input keyevent KEYCODE_DPAD_RIGHT
  sleep 2
  adb exec-out screencap -p >"$dist/tv-wall-right.png"
  adb shell input keyevent KEYCODE_BACK
  site() { echo "{\"site\":\"$1\",\"url\":\"$2\",\"saved\":[],\"profile\":0}"; }
  show site SiteActivity "$(site YouTube https://m.youtube.com/@YouTube)" 25
  # Down to the middle of the page and a click there, then to its end, where it scrolls.
  adb shell input keyevent KEYCODE_DPAD_CENTER
  sleep 12
  adb exec-out screencap -p >"$dist/tv-site-click.png"
  adb shell input keyevent KEYCODE_PAGE_DOWN KEYCODE_PAGE_DOWN KEYCODE_PAGE_DOWN KEYCODE_PAGE_DOWN
  sleep 3
  adb exec-out screencap -p >"$dist/tv-site-scrolled.png"
  # Back closes the page, once it is at its start.
  adb shell input keyevent KEYCODE_BACK
  sleep 2
  show twitch SiteActivity "$(site Twitch https://m.twitch.tv/directory/category/music)" 20
  kill $server
fi
adb logcat -d >"$dist/tv-log.txt"
grep -E "FATAL|panicked|AndroidRuntime: |nuvio" "$dist/tv-log.txt" | tail -20 || true
# Small copies in the log, for looking without downloading.
for picture in "$dist"/tv-*.png; do
  convert "$picture" -resize 800x -quality 45 /tmp/small.jpg && echo "PICTURE $(basename "$picture") $(base64 -w0 /tmp/small.jpg)" || true
done
adb shell pidof $app
