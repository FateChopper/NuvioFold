#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Only for a disposable GitHub Actions runner and its own temporary AVD.
set -euo pipefail
cd "$(dirname "$0")"
test "${GITHUB_ACTIONS:-}" = true
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
img="system-images;android-35;default;x86_64"
sdkmanager --install "$img" > "$RUNNER_TEMP/sdk-log" || { tail -c 1600 "$RUNNER_TEMP/sdk-log"; exit 1; }
echo no | avdmanager create avd --name FoldSmoke --package "$img" --device pixel_6 --force
emulator -avd FoldSmoke -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect -cores 2 -memory 2048 > "$RUNNER_TEMP/emu.log" 2>&1 &
emupid=$!
trap 'adb emu kill >/dev/null 2>&1 || true' EXIT
for n in $(seq 1 100); do
  kill -0 "$emupid" 2>/dev/null || { tail -n 35 "$RUNNER_TEMP/emu.log"; exit 1; }
  if [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" = 1 ]]; then break; fi
  sleep 2
done
adb shell getprop sys.boot_completed | grep 1
adb shell input keyevent 82
adb install dist/NuvioFold-Alpha-1.apk
adb shell am start -W -n com.nuviofold.lab.alpha1/com.nuviofold.lab.MainActivity
sleep 2
adb shell uiautomator dump /sdcard/fold.xml
adb exec-out cat /sdcard/fold.xml > "$RUNNER_TEMP/fold.xml"
for item in 'Open a video' 'Tabletop' 'Book'; do grep -q "$item" "$RUNNER_TEMP/fold.xml"; done
adb exec-out screencap -p > dist/Alpha-1-Android.png
echo 'Verified launch, layout tabs and video picker control on Android 15'
