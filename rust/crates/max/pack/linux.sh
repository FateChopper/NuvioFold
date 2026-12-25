#!/usr/bin/env bash
# Builds NUVIO-MAX-x86_64.AppImage. Needs libmpv 2, FUSE is not needed.
# Build it on the oldest system it should run on: it needs that system's glibc or newer.
# Usage: [ENGINE=path/to/libmpv.so.2] pack/linux.sh OUTPUT_FOLDER
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
out=$(mkdir -p "$1" && cd "$1" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
arch=$(uname -m)
tools=${TOOLS:-$work}
for tool in linuxdeploy/linuxdeploy/releases/download/continuous/linuxdeploy-$arch.AppImage \
  AppImage/appimagetool/releases/download/continuous/appimagetool-$arch.AppImage \
  AppImage/type2-runtime/releases/download/continuous/runtime-$arch; do
  [ -f "$tools/${tool##*/}" ] || curl -sSfL -o "$tools/${tool##*/}" "https://github.com/$tool"
done
for tool in linuxdeploy appimagetool; do cp "$tools/$tool-$arch.AppImage" "$work/$tool"; done
chmod +x "$work/linuxdeploy" "$work/appimagetool"
export APPIMAGE_EXTRACT_AND_RUN=1 NO_STRIP=1

(cd "$here" && cargo build --release --bin nuvio-max)
# The engine from pack/engine.sh, or the system's.
mpv=${ENGINE:-$(ldconfig -p | awk '/libmpv\.so\.2 / {print $NF; exit}')}
app="$work/AppDir"
mkdir -p "$work/icon"
cp "$here/pack/icons/icon-256.png" "$work/icon/nuvio-max.png"
"$work/linuxdeploy" --appdir "$app" -e "${CARGO_TARGET_DIR:-$here/../../target}/release/nuvio-max" \
  -d "$here/pack/nuvio-max.desktop" -i "$work/icon/nuvio-max.png" -l "$mpv" >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }

# Video drivers only work with the libraries of the system they belong to. These copies are for
# systems that have none.
mkdir -p "$app/usr/lib/spare"
for name in libva.so.2 libva-drm.so.2 libva-x11.so.2 libva-wayland.so.2 libvdpau.so.1; do
  [ ! -e "$app/usr/lib/$name" ] || mv "$app/usr/lib/$name" "$app/usr/lib/spare/"
done
rm -f "$app/AppRun"
install -m755 "$here/pack/AppRun" "$app/AppRun"
mkdir -p "$app/usr/share/licenses/nuvio-max"
cp "$here/../../../LICENSE" "$app/usr/share/licenses/nuvio-max/"
cp "$here/ui/fonts/LICENSES.txt" "$app/usr/share/licenses/nuvio-max/fonts.txt"
# The website can't hold files over 100 MiB, so it is packed as small as it gets.
small=()
for option in -Xcompression-level 22 -b 1M; do small+=(--mksquashfs-opt "$option"); done
ARCH=$arch "$work/appimagetool" --runtime-file "$tools/runtime-$arch" "${small[@]}" "$app" "$out/NUVIO-MAX-$arch.AppImage" >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }
ls -lh "$out/NUVIO-MAX-$arch.AppImage"
