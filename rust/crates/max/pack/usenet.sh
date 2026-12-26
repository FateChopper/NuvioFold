#!/usr/bin/env bash
# Gets Nuvio's Usenet engine, a program of its own that the app starts: https://github.com/NuvioMedia/nuvio-usenet-engine
# For computers it is built from the source of the commit below, for Android it is the project's own build.
# Needs git, and for computers Go 1.27 and a C++ compiler (mingw-w64 for Windows, Xcode for macOS).
# Usage: pack/usenet.sh linux|windows|macos|arm64-v8a|armeabi-v7a|x86_64 OUTPUT_FILE
set -euo pipefail
commit=aaaf67ef1fd08db4c8e6202816f7a2d51ae10452
android=usenet-native-7aa1cabcf859a259
target=$1
mkdir -p "$(dirname "$2")"
out=$(cd "$(dirname "$2")" && pwd)/$(basename "$2")
site=https://github.com/NuvioMedia/nuvio-usenet-engine
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

case $target in
  arm64-v8a) sum=aada5f0f528355605ecc45d3f87652819b51bb9cf50fc4fccd169f9bb08121bf ;;
  armeabi-v7a) sum=7de8988e126e9c4e6076967d9ab39f5c06ba04f5809e600200e70cc2e81bb7e1 ;;
  x86_64) sum=f80f7f042072e1ea91af1648e10ec9b62932b18f0438d0ccf1a69931c7c3b8ff ;;
  linux | windows | macos) sum= ;;
  *) echo "Unknown system: $target" >&2; exit 1 ;;
esac
if [ -n "$sum" ]; then
  curl -sSfL --retry 4 -o "$work/engine" "$site/releases/download/$android/libnuvio_usenet-$target.so"
  echo "$sum  $work/engine" | shasum -a 256 -c --quiet
  install -m755 "$work/engine" "$out"
  exit
fi

git init -q "$work/source"
for try in 1 2 3 4; do
  git -C "$work/source" fetch -q --depth 1 "$site" "$commit" && break
  [ "$try" -lt 4 ] || exit 1
  sleep $((try * 5))
done
git -C "$work/source" checkout -q FETCH_HEAD
export CGO_ENABLED=1
build() { (cd "$work/source" && go build -trimpath -buildvcs=false -ldflags="-s -w ${3:-}" -o "$1" "$2"); }
case $target in
  linux) build "$out" ./cmd/nuvio-usenet ;;
  windows)
    GOOS=windows GOARCH=amd64 CC=x86_64-w64-mingw32-gcc CXX=x86_64-w64-mingw32-g++ \
      build "$out" ./cmd/nuvio-usenet -extldflags=-static
    left=$(x86_64-w64-mingw32-objdump -p "$out" | grep -iE 'DLL Name: lib' || true)
    [ -z "$left" ] || { echo "Not packed: $left"; exit 1; }
    ;;
  macos)
    # Go 1.27 needs a newer macOS than the app. On an older one the app says that the engine did not start.
    export MACOSX_DEPLOYMENT_TARGET=12.0
    for kind in arm64:arm64 amd64:x86_64; do
      flags="-O2 -arch ${kind#*:} -mmacosx-version-min=$MACOSX_DEPLOYMENT_TARGET"
      GOOS=darwin GOARCH=${kind%:*} CGO_CFLAGS=$flags CGO_CXXFLAGS=$flags CGO_LDFLAGS=$flags \
        build "$work/${kind%:*}" ./cmd/nuvio-usenet
    done
    lipo -create -output "$out" "$work/arm64" "$work/amd64"
    ;;
esac
ls -lh "$out"
