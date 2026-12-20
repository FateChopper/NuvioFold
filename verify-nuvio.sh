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
pkg=com.nuviofold.lab
adb shell input keyevent 82
adb shell wm dismiss-keyguard || true
adb install test/smoke.apk
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$pkg" | tr -d '\r' | tail -1)
echo "Launcher: $component"
[[ "$component" = "$pkg"/com.nuvio.app.launcher.* ]]
# Test reachability without submitting an account or logging server contents.
publishable=$(sed -n 's/^NUVIO_SUPABASE_ANON_KEY=//p' nuvio-public.properties)
status=$(curl -sS --max-time 15 -H "apikey: $publishable" -o "$RUNNER_TEMP/settings.json" -w '%{http_code}' https://api.nuvio.tv/auth/v1/settings || true)
echo "Public Nuvio authentication settings returned HTTP $status"
if test "$status" = 200; then
  python3 - "$RUNNER_TEMP/settings.json" <<'PY' || true
import json,sys
data=json.load(open(sys.argv[1]))
print("Server identifies email sign-in as enabled:",data.get("external",{}).get("email"))
PY
fi
unset publishable
adb logcat -c
sleep 3
adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$component" || echo "Checking activity state after start returned $?"
sleep 3
if ! adb shell pidof "$pkg" && ! adb logcat -d -b crash | grep -q "$pkg"; then
  adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 || true
fi
for i in $(seq 1 14); do
  sleep 4
  if ! adb shell pidof "$pkg"; then
    if adb logcat -d -b crash | grep -q "$pkg"; then break; fi
    continue
  fi
  adb shell uiautomator dump /sdcard/nuvio.xml >/dev/null 2>&1 || continue
  adb exec-out cat /sdcard/nuvio.xml > "$RUNNER_TEMP/nu.xml"
  if python3 - "$RUNNER_TEMP/nu.xml" <<'PY'
import re,sys,xml.etree.ElementTree as et
words = [node.get(attr,'')[:120] for node in et.parse(sys.argv[1]).iter() if node.get('package')=='com.nuviofold.lab' for attr in ('text','content-desc') if node.get(attr)]
print('Android UI:',words[:18])
if not re.search(r'sign in|welcome|start watching|get started|account|log in|language|continue|custom server|sign up|use as guest|email', ' '.join(words),re.I): sys.exit(1)
PY
  then
    sleep 2
    adb shell pidof "$pkg"
    adb exec-out screencap -p > output/NuvioFold-Android.png
    test -s output/NuvioFold-Android.png
    echo 'Verified Nuvio onboarding in the Android 15 lab build.'
    exit 0
  fi
done
adb exec-out screencap -p > output/diagnostic.png || true
adb logcat -b crash -d -t 120 | cut -c 1-320 || true
adb logcat -d | grep -E 'AndroidRuntime|ActivityTaskManager.*nuvio|FATAL EXCEPTION|Fatal signal|ExceptionInInitializer|UnsatisfiedLinkError' | tail -90 | cut -c 1-320 || true
adb shell dumpsys activity activities | grep -m2 'ResumedActivity' || true
exit 1
