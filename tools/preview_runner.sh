#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
mkdir -p output
# Use the ordinary Android 15 AVD and install checks, then launch the
# x86-only test entry point. Neither the user account nor a provider is used.
sed -e '/^# Test reachability/,$d' -e 's/720x1500/1280x1304/' \
    -e 's/density 300/density 208/' -e 's/animator_duration_scale 0/animator_duration_scale 1/' \
    android/verify-nuvio.sh > android/preview-run.sh
cat >> android/preview-run.sh <<'RUN'
android_cmd shell settings put system screen_off_timeout 1800000
android_cmd shell input keyevent KEYCODE_WAKEUP
android_cmd shell wm dismiss-keyguard
android_cmd shell settings put secure accessibility_captioning_enabled 1
# Start the disposable Android 15 AVD with gesture navigation for a
# transient system taskbar. Do not change the player or crop the display.
android_cmd shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
android_cmd shell cmd uimode night yes
# Give Quickstep time to finish the density switch before requesting playback.
sleep 5
android_cmd shell settings put secure immersive_mode_confirmations confirmed
android_cmd logcat -c
android_cmd shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$component" --ez tabletopDemo true
/usr/bin/python3 -u tools/capture_playback.py || {
    android_cmd logcat -d -b crash -t 100 | grep -E 'FATAL|Exception|Error|at com.nuvio' | head -40 | cut -c1-230 || true
    android_cmd logcat -d | grep -Ei 'Decoder failed|playback error|fatal signal|errorCode|FileNotFound|failed to load|no such file|ExoPlaybackException|SubtitleDecoderException' | tail -20 | cut -c1-170 || true
    exit 1
}
proof=$(android_cmd logcat -d -s "FoldProof:I" "FoldLens:W" "NuvioFold:W")
grep -F 'Compiled the live dock shader' <<< "$proof"
grep -F 'Drew the player lens on a hardware canvas' <<< "$proof"
RUN
bash -n android/preview-run.sh
