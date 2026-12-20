#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Round-trip the public request bridge with a throwaway certificate and tiny fixture.
set -euo pipefail
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
umask 077
cp android/OfflineSigner.java android/offline-sign.sh "$tmp/"
cd "$tmp"
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | grep -E '/[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -1)
platform=$(find "$ANDROID_HOME/platforms" -name android.jar | sort -V | tail -1)
cat > AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.example.fixture" android:versionCode="1">
    <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35"/>
    <application android:hasCode="false" android:label="Test"/>
</manifest>
XML
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml -o original.apk
"$tools/zipalign" -P 16 4 original.apk input.apk
openssl req -newkey rsa:3072 -x509 -nodes -days 1 -subj "/CN=Disposable test" -keyout test.key -out fold-release.pem 2>/dev/null
bash offline-sign.sh input.apk > request.txt
grep '^FOLD_SIGN_REQUEST ' request.txt | cut -d ' ' -f2 | base64 -d > request
openssl dgst -sha256 -sign test.key request | base64 -w0 > reply
bash offline-sign.sh input.apk signed.apk reply
"$tools/apksigner" verify --verbose signed.apk
printf 'AAAA\n' > wrong
if bash offline-sign.sh input.apk invalid.apk wrong >/dev/null 2>&1; then exit 1; fi
test ! -f invalid.apk
echo 'Offline signature verified. Invalid signature rejected.'
