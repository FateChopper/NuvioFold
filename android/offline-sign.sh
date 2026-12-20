#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tools="$ANDROID_HOME/build-tools/36.0.0"
if [[ ! -f "$tools/lib/apksigner.jar" ]]; then
    tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | grep -E '/[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -1)
fi
jar="$tools/lib/apksigner.jar"
test -s "$jar"
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
javac -cp "$jar" -d "$dir" "$here/OfflineSigner.java"
offline_sign() {
    java -cp "$dir:$jar" OfflineSigner "$here/fold-release.pem" "$@"
}
if [[ "$#" == 1 ]]; then
    sha256sum "$1"
    offline_sign "$1" "$dir/request.apk"
elif [[ "$#" == 3 ]]; then
    test ! -e "$2"
    offline_sign "$1" "$dir/complete.apk" "$3"
    "$tools/apksigner" verify --verbose --print-certs "$dir/complete.apk" > "$dir/report"
    cat "$dir/report"
    cert=$(openssl x509 -in "$here/fold-release.pem" -outform DER | sha256sum | cut -c1-64)
    grep -F "certificate SHA-256 digest: $cert" "$dir/report"
    "$tools/zipalign" -c -P 16 4 "$dir/complete.apk"
    cp "$dir/complete.apk" "$2"
else
    echo "Provide an aligned input, optionally followed by the output and public signature file" >&2
    exit 2
fi
