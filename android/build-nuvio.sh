#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
cd "$(dirname "$0")"
base=451f164b350b9d0151ae31ec078661b47876b1e6
[[ "$(git -C mobile rev-parse HEAD)" = "$base" ]]
test -z "$(git -C mobile status --porcelain)"
test ! -e mobile/local.properties
mkdir -p output test
python3 feature_check.py mobile
python3 prepare-nuvio.py mobile
# The only public configuration values are from https://nuvio.tv/docs/server-api.
export NUVIO_SUPABASE_URL=https://api.nuvio.tv
export NUVIO_SUPABASE_ANON_KEY="$(sed -n 's/^NUVIO_SUPABASE_ANON_KEY=//p' nuvio-public.properties)"
export NUVIO_SUPABASE_FALLBACK_URL=""
[[ "$NUVIO_SUPABASE_ANON_KEY" =~ ^sb_publishable_[A-Za-z0-9_-]+$ ]]
cd mobile
# Include the corresponding source before creating any machine-local build files.
git add -- androidApp composeApp iosApp/Configuration/Version.xcconfig
git diff --cached --binary HEAD > ../output/NuvioFold-changes.patch
git archive --format=zip --prefix=NuvioFold-Mobile/ -o ../output/NuvioFold-Mobile-source.zip "$(git write-tree)"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"; rm -f local.properties' EXIT
# Nuvio's GenerateRuntimeConfigs task requires this input even with env-only settings.
: > local.properties
source ../version.properties
bash gradlew :androidApp:assembleFullRelease -Pnuvio.android.distribution=full \
  "-Pnuvio.app.versionName=$VERSION" \
  "-Pnuvio.phoneAi=${NUVIO_PHONE_AI:-false}" \
  -Pkotlin.compiler.execution.strategy=in-process --no-daemon --no-configuration-cache --max-workers=2 \
  '-Dorg.gradle.jvmargs=-Xmx9g -XX:MaxMetaspaceSize=1536m -Dfile.encoding=UTF-8' --console=plain
# R8 is on (androidApp's default): keep the mapping with the release to read its stack traces.
mapping=$(find androidApp/build/outputs/mapping -name mapping.txt -path '*fullRelease*' -print -quit)
test -s "$mapping"
cp "$mapping" ../output/mapping.txt
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | grep -E '/[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -1)
for abi in arm64-v8a x86_64; do
    file=$(find androidApp/build/outputs/apk/full/release -name "*$abi*.apk" -print -quit)
    test -s "$file"
    "$tools/zipalign" -f -P 16 4 "$file" "$tmp/$abi.apk"
    file="$tmp/$abi.apk"
    "$tools/zipalign" -c -P 16 4 "$file"
    "$tools/aapt" dump badging "$file" > "$tmp/app"
    grep -F "package: name='com.nuviofold.mobile' versionCode='$CODE' versionName='$VERSION'" "$tmp/app"
    grep -F 'launchable-activity:' "$tmp/app" | grep -F "label='Nuvio Fold'"
    if grep -q '^application-debuggable' "$tmp/app"; then exit 1; fi
    python3 - "$file" "$abi" <<'PY'
import os,sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    assert z.testzip() is None
    assert any(n.startswith('lib/'+sys.argv[2]+'/') for n in z.namelist())
    markers=[os.environ[k].encode() for k in ('NUVIO_SUPABASE_URL','NUVIO_SUPABASE_ANON_KEY')]
    markers += [b'api.github.com/repos/FateChopper/NuvioFold/',b'Lcom/nuvio/app/MainActivity;',b'Lcom/nuvio/app/foldable/FoldPostureProviderKt;',
                b'Lcom/nuvio/app/FoldOptions;',b'Lcom/nuvio/app/AdaptiveRefresh;',b'FoldEpisodeFinderKt;',b'TabletopSubtitlesKt;',
                b'Lcom/nuvio/app/EffectsPolicy;',b'Lcom/nuvio/app/FoldEffects;',b'ScrubPreviewTile',b'CaptionPlacementTile']
    for n in z.namelist():
        if n.startswith('classes') and n.endswith('.dex'):
            buf=z.read(n)
            markers=[m for m in markers if m not in buf]
    if markers: raise SystemExit('Missing Nuvio build markers: '+str(len(markers)))
print('Verified Nuvio Mobile, Fold integration, ABI, official client settings and release feed.')
PY
    if [[ "$abi" = arm64-v8a ]]; then
        cp "$file" ../output/arm64.unsigned
    else
        # This short-lived identity signs only an x86 emulator and a version fixture.
        export TEST_PASS="$(openssl rand -hex 30)"
        keytool -genkeypair -alias test -keystore "$tmp/emulator.p12" -storetype PKCS12 -keyalg RSA -keysize 2048 -dname "CN=Emulator only" -storepass:env TEST_PASS -validity 2 -noprompt
        cat > "$tmp/AndroidManifest.xml" <<XML
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.nuviofold.mobile" android:versionCode="$((CODE-1))">
    <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35"/>
    <application android:hasCode="false" android:label="Nuvio Fold"/>
</manifest>
XML
        platform=$(find "$ANDROID_HOME/platforms" -name android.jar | sort -V | tail -1)
        "$tools/aapt2" link -I "$platform" --manifest "$tmp/AndroidManifest.xml" -o "$tmp/prior.apk"
        for mode in prior smoke; do
            input="$file"
            if [[ "$mode" == prior ]]; then input="$tmp/prior.apk"; fi
            "$tools/apksigner" sign --ks "$tmp/emulator.p12" --ks-pass env:TEST_PASS --v4-signing-enabled false --out "../test/$mode.apk" "$input"
            "$tools/apksigner" verify "../test/$mode.apk"
        done
        unset TEST_PASS
    fi
done
(cd ../output && sha256sum arm64.unsigned NuvioFold-Mobile-source.zip mapping.txt)
