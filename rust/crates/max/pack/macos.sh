#!/usr/bin/env bash
# Builds NUVIO MAX.app and its disk image for the Mac it runs on.
# Needs `brew install mpv dylibbundler`. The app is signed for this build only, not by Apple.
# Usage: pack/macos.sh OUTPUT_FOLDER
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
out=$(mkdir -p "$1" && cd "$1" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
arch=$(uname -m)
system=$(sw_vers -productVersion | cut -d. -f1)
version=$(sed -n 's/^version = "\(.*\)"/\1/p' "$here/Cargo.toml" | head -1)
app="$work/image/NUVIO MAX.app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Frameworks" "$app/Contents/Resources"
(cd "$here" && cargo build --release --bin nuvio-max)
cp "${CARGO_TARGET_DIR:-$here/../../target}/release/nuvio-max" "$app/Contents/MacOS/"
cp "$here/pack/icons/icon.icns" "$here/../../../LICENSE" "$app/Contents/Resources/"
# Homebrew builds its libraries for the system they are installed on, so that is the oldest one.
sed -e "s/@VERSION@/$version/" -e "s/@SYSTEM@/$system.0/" "$here/pack/Info.plist" >"$app/Contents/Info.plist"

mpv="$app/Contents/Frameworks/libmpv.2.dylib"
cp -L "$(brew --prefix)/lib/libmpv.2.dylib" "$mpv"
chmod u+w "$mpv"
dylibbundler -of -b -x "$mpv" -d "$app/Contents/Frameworks" -p @loader_path/ </dev/null >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }
install_name_tool -id @loader_path/libmpv.2.dylib "$mpv"
left=$(otool -L "$app"/Contents/Frameworks/*.dylib | grep -E "^\s+(/opt/homebrew|/usr/local)" || true)
[ -z "$left" ] || { echo "Not packed: $left"; exit 1; }
find "$app/Contents/Frameworks" -name '*.dylib' -exec codesign --force --sign - {} +
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
ln -s /Applications "$work/image/Applications"
hdiutil create -quiet -volname "NUVIO MAX" -srcfolder "$work/image" -ov -format UDZO "$out/NUVIO-MAX-macos-$arch.dmg"
ls -lh "$out"
