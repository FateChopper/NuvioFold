#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
# Some GPU backends can stop the emulator when Compose draws its first frame.
# Fall back only if the emulator itself exits. Application failures still fail this test.
if [[ -z "${FOLD_TEST_GPU:-}" ]]; then
  code=0
  FOLD_TEST_GPU=off bash "$0" || code=$?
  if [[ "$code" = 72 ]]; then
    echo 'Emulator disconnected. Retrying on a fresh guest.'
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
  sleep 1
  kill -KILL "$emupid" 2>/dev/null || true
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
pkg=com.nuviofold.mobile
source "$(dirname "$0")/version.properties"
android_cmd shell input keyevent 82
android_cmd shell wm size 720x1500
android_cmd shell wm density 300
android_cmd shell settings put global window_animation_scale 0
android_cmd shell settings put global transition_animation_scale 0
android_cmd shell settings put global animator_duration_scale 0
android_cmd shell wm dismiss-keyguard || true
# Both APKs use the same disposable test key. Check Android's package record
# before launching the real app, so a fresh install cannot pass as an upgrade.
function installed_identity() {
  local expected=$1 details installed_uid first_install version
  details=$(android_cmd shell dumpsys package "$pkg" | tr -d '\r') || return 1
  version=$(sed -nE 's/^[[:space:]]*versionCode=([0-9]+)([[:space:]].*)?$/\1/p' <<< "$details")
  first_install=$(sed -nE 's/^[[:space:]]*firstInstallTime=(.+)$/\1/p' <<< "$details")
  installed_uid=$(android_cmd shell cmd package list packages -U --user 0 "$pkg" | tr -d '\r' |
    awk -v target="package:$pkg" '$1 == target && $2 ~ /^uid:[0-9]+$/ {print substr($2,5)}') || return 1
  if [[ "$version" != "$expected" || ! "$installed_uid" =~ ^[0-9]+$ ||
        ! "$first_install" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}[[:space:]][0-9]{2}:[0-9]{2}:[0-9]{2} ]]; then
    echo "Could not verify $pkg versionCode=$expected, UID and firstInstallTime" >&2
    return 1
  fi
  printf '%s %s\n' "$installed_uid" "$first_install"
}
timeout 75s adb install test/prior.apk
before=$(installed_identity "$((CODE-1))")
# Package manager timestamps can be reported at one-second resolution.
sleep 2
timeout 75s adb install -r test/smoke.apk
after=$(installed_identity "$CODE")
[[ "$before" = "$after" ]] || { echo 'Update changed the package UID or firstInstallTime.' >&2; exit 1; }
echo "Verified $pkg update from versionCode $((CODE-1)) to $CODE with retained UID and firstInstallTime."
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
  # After resizing a fresh AVD, Quickstep can time out over onboarding.
  # Only dismiss that specific Android system dialog. An app ANR still fails.
  if grep -q "Quickstep isn" "$RUNNER_TEMP/nu.xml" &&
     android_cmd shell dumpsys window windows | grep -E 'mCurrentFocus=.*Application Not Responding: com.android.launcher3' >/dev/null; then
    xy=$(python3 - "$RUNNER_TEMP/nu.xml" <<'PYLAUNCHER'
import re,sys,xml.etree.ElementTree as et
for node in et.parse(sys.argv[1]).iter("node"):
    if node.get("text")=="Close app" and node.get("package")=="android":
        x,y,r,b = map(int,re.findall(r"\d+",node.get("bounds")))
        print((x+r)//2,(y+b)//2)
        break
PYLAUNCHER
    )
    if [[ "$xy" =~ ^[0-9]+[[:space:]][0-9]+$ ]]; then
      echo "Dismissing the AVD launcher timeout."
      android_cmd shell input tap ${xy% *} ${xy#* }
      continue
    fi
  fi
  if python3 - "$RUNNER_TEMP/nu.xml" "$pkg" <<'PY'
import re,sys,xml.etree.ElementTree as et
words = [node.get(attr,'')[:120] for node in et.parse(sys.argv[1]).iter() if node.get('package')==sys.argv[2] for attr in ('text','content-desc') if node.get(attr)]
print('Android UI:',words[:18])
if not re.search(r'sign in|welcome|start watching|get started|account|log in|language|continue|custom server|sign up|use as guest|email', ' '.join(words),re.I): sys.exit(1)
PY
  then
    sleep 2
    android_cmd shell pidof "$pkg"
    android_cmd exec-out screencap -p > output/NuvioFold-Android.png
    test -s output/NuvioFold-Android.png
    echo 'Verified Nuvio onboarding in the Android 15 Nuvio Fold build.'
    exit 0
  fi
done
android_cmd exec-out screencap -p > output/diagnostic.png || true
android_cmd logcat -b crash -d -t 120 | cut -c 1-320 || true
android_cmd logcat -d | grep -E 'AndroidRuntime|ActivityTaskManager.*nuvio|FATAL EXCEPTION|Fatal signal|ExceptionInInitializer|UnsatisfiedLinkError' | tail -90 | cut -c 1-320 || true
android_cmd shell dumpsys activity activities | grep -m2 'ResumedActivity' || true
exit 1
