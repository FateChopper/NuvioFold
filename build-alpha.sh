#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# A separate, permission-free Alpha 1 app. Never use this signer for the main app.
set -euo pipefail
cd "$(dirname "$0")"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME}}"
tools=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d -name '[0-9]*' | grep -E '/[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -1)
platform="$sdk/platforms/android-35/android.jar"
test -f "$platform" && test -x "$tools/d8" || { echo "Need Android platform 35 and Build Tools"; exit 1; }
export PATH="$tools:$PATH"
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
out="$PWD/dist"
apk="$out/NuvioFold-Alpha-1.apk"
mkdir -p "$temp/res/drawable" "$temp/java" "$temp/dex" "$out"
cp fold_mark.xml "$temp/res/drawable/"
aapt2 compile --dir "$temp/res" -o "$temp/resources.zip"
aapt2 link -o "$temp/base.apk" -I "$platform" --manifest AndroidManifest.xml "$temp/resources.zip"
javac --release 8 -encoding UTF-8 -classpath "$platform" -d "$temp/java" MainActivity.java PlayerActivity.java
jar cf "$temp/classes.jar" -C "$temp/java" .
d8 --release --lib "$platform" --min-api 24 --output "$temp/dex" "$temp/classes.jar"
(cd "$temp/dex" && zip -q -0 "$temp/base.apk" classes.dex)
zipalign -f 4 "$temp/base.apk" "$temp/aligned.apk"
# A fresh lab identity for this one-off preview. The runner destroys it on exit.
umask 077
export FOLD_PASS=$(openssl rand -hex 32)
keytool -genkeypair -storetype PKCS12 -keystore "$temp/alpha.p12" -alias lab -validity 10000 \
    -keyalg RSA -keysize 3072 -dname "CN=Nuvio Fold Alpha 1" -storepass:env FOLD_PASS -noprompt
apksigner sign --ks "$temp/alpha.p12" --ks-key-alias lab --ks-pass env:FOLD_PASS \
    --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
    --out "$apk" "$temp/aligned.apk"
unset FOLD_PASS
apksigner verify --verbose --print-certs "$apk" | tee "$temp/verified.txt"
grep -Fq 'Verified using v2 scheme (APK Signature Scheme v2): true' "$temp/verified.txt"
zipalign -c 4 "$apk"
unzip -tq "$apk"
aapt dump badging "$apk" > "$temp/badging"
grep -F "package: name='com.nuviofold.lab.alpha1' versionCode='1' versionName='1.2.0-alpha.1'" "$temp/badging"
grep -F "launchable-activity: name='com.nuviofold.lab.MainActivity'" "$temp/badging"
if grep -Eq '^(application-debuggable|uses-permission)' "$temp/badging"; then echo 'Unexpected debug flag or permission'; exit 1; fi
(cd "$out" && sha256sum NuvioFold-Alpha-1.apk | tee NuvioFold-Alpha-1.apk.sha256)
