#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
img="system-images;android-35;default;x86_64"
sdkmanager --install "$img" > "$RUNNER_TEMP/sdk-log" || { tail -c 1400 "$RUNNER_TEMP/sdk-log"; exit 1; }
echo no | avdmanager create avd --name FoldSmoke --package "$img" --device pixel_6 --force
emulator -avd FoldSmoke -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect -cores 2 -memory 3072 > "$RUNNER_TEMP/emu.log" 2>&1 &
emupid=$!
trap 'adb emu kill >/dev/null 2>&1 || true' EXIT
for n in $(seq 1 110); do
  kill -0 "$emupid" 2>/dev/null || { tail -n 24 "$RUNNER_TEMP/emu.log"; exit 1; }
  if [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" = 1 ]]; then break; fi
  sleep 2
done
adb shell getprop sys.boot_completed | grep 1
adb shell input keyevent 82
adb install test/smoke.apk
adb shell am start -W -n com.nuviofold.lab/com.nuvio.app.launcher.AppIconDefault
for i in $(seq 1 15); do
  sleep 3
  adb shell uiautomator dump /sdcard/nuvio.xml >/dev/null 2>&1 || continue
  adb exec-out cat /sdcard/nuvio.xml > "$RUNNER_TEMP/nu.xml"
  if grep -q 'package="com.nuviofold.lab"' "$RUNNER_TEMP/nu.xml" && grep -Eiq 'sign in|[Ww]elcome|[Gg]et started|account|log in|[Ll]anguage|continue|[Cc]ustom server' "$RUNNER_TEMP/nu.xml"; then
    adb exec-out screencap -p > output/NuvioFold-Android.png
    python3 - "$RUNNER_TEMP/nu.xml" <<'PY'
import sys,xml.etree.ElementTree as et
print([node.get('text','')[:95] for node in et.parse(sys.argv[1]).iter() if node.get('package')=='com.nuviofold.lab' and node.get('text')][:15])
PY
    echo 'Verified actual Nuvio onboarding in the Android 15 lab build.'
    exit 0
  fi
done
adb exec-out screencap -p > output/diagnostic.png
adb logcat -b crash -d -t 45
adb shell dumpsys activity activities | grep -m2 'ResumedActivity' || true
exit 1
