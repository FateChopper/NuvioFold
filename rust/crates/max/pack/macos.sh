#!/usr/bin/env bash
# Builds NUVIO MAX.app and its disk image, for Apple silicon and Intel, macOS 11 and later. Runs on any Mac with Go 1.27.
# The app is signed for this build only, not by Apple.
# Usage: [ENGINE=libmpv.dylib] pack/macos.sh OUTPUT_FOLDER
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
out=$(mkdir -p "$1" && cd "$1" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
export MACOSX_DEPLOYMENT_TARGET=11.0
version=$(sed -n 's/^version = "\(.*\)"/\1/p' "$here/Cargo.toml" | head -1)
app="$work/image/NUVIO MAX.app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Frameworks" "$app/Contents/Resources" "$work/mpv"
targets="${CARGO_TARGET_DIR:-$here/../../target}"
for target in aarch64-apple-darwin x86_64-apple-darwin; do
  rustup target add "$target"
  (cd "$here" && cargo build --release --bin nuvio-max --target "$target")
done
lipo -create -output "$app/Contents/MacOS/nuvio-max" "$targets"/{aarch64,x86_64}-apple-darwin/release/nuvio-max
cp "$here/pack/icons/icon.icns" "$here/../../../LICENSE" "$here/ui/fonts/LICENSES.txt" "$here/pack/ai-license.txt" "$here/pack/plugins-license.txt" "$here/pack/usenet-license.txt" "$app/Contents/Resources/"
"$here/pack/usenet.sh" macos "$app/Contents/MacOS/nuvio-usenet"
# macOS reads three numbers only.
sed -e "s/@NAME@/$version/" -e "s/@VERSION@/${version%%-*}/" -e "s/@SYSTEM@/$MACOSX_DEPLOYMENT_TARGET/" "$here/pack/Info.plist" >"$app/Contents/Info.plist"

# The video engine, unless there is one from an earlier time.
engine=${ENGINE:-}
[ -n "$engine" ] || { "$here/pack/engine-mac.sh" "$work/mpv" && engine="$work/mpv/libmpv.dylib"; }
packed="$app/Contents/Frameworks/libmpv.dylib"
cp "$engine" "$packed"
chmod u+w "$packed"
install_name_tool -id @loader_path/libmpv.dylib "$packed"
left=$(otool -L "$app"/Contents/Frameworks/*.dylib | grep -E "^\s+(/opt|/usr/local|/nix|@rpath)" || true)
[ -z "$left" ] || { echo "Not packed: $left"; exit 1; }
find "$app/Contents/Frameworks" -name '*.dylib' -exec codesign --force --sign - {} +
codesign --force --sign - "$app/Contents/MacOS/nuvio-usenet"
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
ln -s /Applications "$work/image/Applications"
hdiutil create -quiet -volname "NUVIO MAX" -srcfolder "$work/image" -ov -format UDZO "$out/NUVIO-MAX-macos.dmg"
ls -lh "$out"
