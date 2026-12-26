#!/usr/bin/env bash
# Builds NUVIO MAX.app and its disk image, for Apple silicon and Intel, macOS 11 and later. Runs on any Mac.
# The app is signed for this build only, not by Apple.
# Usage: pack/macos.sh OUTPUT_FOLDER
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
cp "$here/pack/icons/icon.icns" "$here/../../../LICENSE" "$here/ui/fonts/LICENSES.txt" "$here/pack/ai-license.txt" "$here/pack/plugins-license.txt" "$app/Contents/Resources/"
# macOS reads three numbers only.
sed -e "s/@NAME@/$version/" -e "s/@VERSION@/${version%%-*}/" -e "s/@SYSTEM@/$MACOSX_DEPLOYMENT_TARGET/" "$here/pack/Info.plist" >"$app/Contents/Info.plist"

# mpv 0.36 and FFmpeg 6, built by the media-kit project for both kinds of Mac.
mpv=v0.7.3
name=libmpv-libs_${mpv}_macos-universal-video-full
curl -sSfL --retry 3 -o "$work/mpv.tar.gz" "https://github.com/media-kit/libmpv-darwin-build/releases/download/$mpv/$name.tar.gz"
echo "f570695d8ba8534835dd4cba0b6e275579c1c22c01a9da0442748ca37e2daac1  $work/mpv.tar.gz" | shasum -a 256 -c -
tar xzf "$work/mpv.tar.gz" -C "$work/mpv"
# Its FFmpeg leaves out the filters for night mode, volume normalization and downmixing, so that one library is built again here
# from the same version, for both kinds of Mac.
curl -sSfL --retry 4 -o "$work/ffmpeg.tar.gz" https://codeload.github.com/FFmpeg/FFmpeg/tar.gz/refs/tags/n6.0
echo "9a1fa94608300e835bf89bdfcd7d77deceba67bff3494f609816f84bd69a459e  $work/ffmpeg.tar.gz" | shasum -a 256 -c -
for kind in arm64 x86_64; do
  mkdir "$work/$kind" && tar xzf "$work/ffmpeg.tar.gz" -C "$work/$kind" --strip-components 1
  (
    cd "$work/$kind"
    ./configure --disable-all --disable-autodetect --disable-asm --disable-debug --enable-shared --disable-static \
      --enable-small --enable-version3 --enable-pthreads --enable-avfilter --enable-swresample --enable-swscale \
      --enable-filter=overlay,equalizer,aresample,scale,acompressor,alimiter,dynaudnorm,pan --install-name-dir=@rpath \
      --enable-cross-compile --target-os=darwin --arch="$kind" --cc="clang -arch $kind" >log 2>&1 || { tail -30 log; exit 1; }
    make -j"$(sysctl -n hw.ncpu)" >log 2>&1 || { tail -30 log; exit 1; }
  )
done
lipo -create -output "$work/mpv/$name/libavfilter.dylib" "$work"/{arm64,x86_64}/libavfilter/libavfilter.9.dylib
for own in avutil.58 swresample.4 swscale.7; do
  install_name_tool -change "@rpath/lib$own.dylib" "@rpath/lib${own%.*}.dylib" "$work/mpv/$name/libavfilter.dylib"
done
for library in "$work/mpv/$name"/*.dylib; do
  packed="$app/Contents/Frameworks/$(basename "$library")"
  cp "$library" "$packed"
  chmod u+w "$packed"
  install_name_tool -id "@loader_path/$(basename "$library")" "$packed"
  for needed in $(otool -L "$packed" | grep -oE '@rpath/[^ ]+' | sort -u); do
    install_name_tool -change "$needed" "@loader_path/${needed#@rpath/}" "$packed"
  done
done
left=$(otool -L "$app"/Contents/Frameworks/*.dylib | grep -E "^\s+(/opt|/usr/local|/nix|@rpath)" || true)
[ -z "$left" ] || { echo "Not packed: $left"; exit 1; }
find "$app/Contents/Frameworks" -name '*.dylib' -exec codesign --force --sign - {} +
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
ln -s /Applications "$work/image/Applications"
hdiutil create -quiet -volname "NUVIO MAX" -srcfolder "$work/image" -ov -format UDZO "$out/NUVIO-MAX-macos.dmg"
ls -lh "$out"
