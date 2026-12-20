#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
# Some GPU backends can stop the emulator when Compose draws its first frame.
# Fall back only if the emulator itself exits. Application failures still fail this test.
if [[ -z "${FOLD_TEST_GPU:-}" ]]; then
  code=0
  FOLD_TEST_GPU=swiftshader bash "$0" || code=$?
  if [[ "$code" = 72 ]]; then
    echo 'Emulator disconnected. Retrying with guest graphics.'
    FOLD_TEST_GPU=off bash "$0"
    exit $?
  fi
  exit "$code"
fi
echo "Android 15 test graphics mode: $FOLD_TEST_GPU"
function android_cmd() { timeout -k 5s 25s adb "$@"; }
img="system-images;android-35;default;x86_64"
sdkmanager --install "$img" > "$RUNNER_TEMP/sdk-log" || { tail -c 1400 "$RUNNER_TEMP/sdk-log"; exit 1; }
echo no | avdmanager create avd --name FoldSmoke --package "$img" --device pixel_6 --force
emulator -avd FoldSmoke -no-window -no-audio -no-snapshot -no-boot-anim -gpu "$FOLD_TEST_GPU" -feature -Vulkan -cores 2 -memory 4096 > "$RUNNER_TEMP/emu.log" 2>&1 &
emupid=$!
function stop_android_test() {
  local result=$?
  if [[ "$result" != 0 ]]; then
    tail -n 28 "$RUNNER_TEMP/emu.log" | grep -viE 'token|auth|key|jwt|grpc' | cut -c1-240 || true
    if ! kill -0 "$emupid" 2>/dev/null || ! timeout 4s adb get-state 2>/dev/null | grep -q '^device'; then
      result=72
    fi
  fi
  timeout 5s adb emu kill >/dev/null 2>&1 || true
  kill "$emupid" >/dev/null 2>&1 || true
  wait "$emupid" || true
  exit "$result"
}
trap stop_android_test EXIT
for n in $(seq 1 110); do
  kill -0 "$emupid" 2>/dev/null || { exit 72; }
  if [[ "$(android_cmd shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" = 1 ]]; then break; fi
  sleep 2
done
android_cmd shell getprop sys.boot_completed | grep 1
pkg=com.nuviofold.alpha3
android_cmd shell input keyevent 82
android_cmd shell wm size 720x1500
android_cmd shell wm density 300
android_cmd shell settings put global window_animation_scale 0
android_cmd shell settings put global transition_animation_scale 0
android_cmd shell settings put global animator_duration_scale 0
android_cmd shell wm dismiss-keyguard || true
timeout 75s adb install test/smoke.apk
component=$(android_cmd shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$pkg" | tr -d '\r' | tail -1)
echo "Launcher: $component"
[[ "$component" = "$pkg"/com.nuvio.app.launcher.* ]]
# Test reachability without submitting an account or logging server contents.
publishable=$(sed -n 's/^NUVIO_SUPABASE_ANON_KEY=//p' "$(dirname "$0")/nuvio-public.properties")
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
android_cmd logcat -c
android_cmd shell settings put system screen_off_timeout 1800000
android_cmd shell input keyevent KEYCODE_WAKEUP
android_cmd shell wm dismiss-keyguard
sleep 3
android_cmd shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$component" || echo "Checking activity state after start returned $?"
sleep 3
kill -0 "$emupid" || exit 72
android_cmd get-state
if ! android_cmd shell pidof "$pkg" && ! android_cmd logcat -d -b crash | grep -q "$pkg"; then
  android_cmd shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 || true
fi
for i in $(seq 1 14); do
if test "$i" = 4; then
  android_cmd shell dumpsys window | grep -E "mCurrentFocus=|mFocusedApp=" || true
  android_cmd shell input keyevent KEYCODE_WAKEUP
  android_cmd shell wm dismiss-keyguard
  android_cmd shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$component"
fi
  sleep 4
  kill -0 "$emupid" || exit 72
  if ! android_cmd shell pidof "$pkg"; then
    if android_cmd logcat -d -b crash | grep -q "$pkg"; then break; fi
    continue
  fi
  android_cmd shell uiautomator dump /sdcard/nuvio.xml >/dev/null 2>&1 || continue
  android_cmd exec-out cat /sdcard/nuvio.xml > "$RUNNER_TEMP/nu.xml"
  if python3 - "$RUNNER_TEMP/nu.xml" <<'PY'
import re,sys,xml.etree.ElementTree as et
words = [node.get(attr,'')[:120] for node in et.parse(sys.argv[1]).iter() if node.get('package')=='com.nuviofold.alpha3' for attr in ('text','content-desc') if node.get(attr)]
print('Android UI:',words[:18])
if not re.search(r'sign in|welcome|start watching|get started|account|log in|language|continue|custom server|sign up|use as guest|email', ' '.join(words),re.I): sys.exit(1)
PY
  then
    sleep 2
    android_cmd shell pidof "$pkg"
    android_cmd exec-out screencap -p > output/NuvioFold-Android.png
    test -s output/NuvioFold-Android.png
    echo 'Verified Nuvio onboarding in the Android 15 Alpha 3 build.'
    exit 0
  fi
done
android_cmd exec-out screencap -p > output/diagnostic.png || true
android_cmd logcat -b crash -d -t 120 | cut -c 1-320 || true
android_cmd logcat -d | grep -E 'AndroidRuntime|ActivityTaskManager.*nuvio|FATAL EXCEPTION|Fatal signal|ExceptionInInitializer|UnsatisfiedLinkError' | tail -90 | cut -c 1-320 || true
android_cmd shell dumpsys activity activities | grep -m2 'ResumedActivity' || true
exit 1
