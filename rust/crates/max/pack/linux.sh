#!/usr/bin/env bash
# Builds NUVIO-MAX-x86_64.AppImage. Needs libmpv 2 and the libraries under `opened` below, FUSE is not needed.
# It also needs what pack/usenet.sh needs.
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

# Drivers, sound and letters only work with the libraries of the system they belong to. These copies are for
# systems that lack one. Each has a folder of its own, so AppRun can add just the ones that are missing.
spare() {
  mkdir -p "$app/usr/lib/spare/$1"
  if [ -e "$app/usr/lib/$1" ]; then mv "$app/usr/lib/$1" "$app/usr/lib/spare/$1/"; else cp -L "$2" "$app/usr/lib/spare/$1/$1"; fi
}
system() { ldconfig -p | awk -v name="$1" '$1 == name && /x86-64|aarch64/ {print $NF; exit}'; }
for name in libva.so.2 libva-drm.so.2 libva-x11.so.2 libva-wayland.so.2 libvdpau.so.1; do
  [ ! -e "$app/usr/lib/$name" ] || spare "$name"
done
# What the window opens by itself, so no file names it.
opened=()
for name in libxkbcommon-x11.so.0 libX11-xcb.so.1 libXcursor.so.1 libXi.so.6 libwayland-client.so.0; do
  path=$(system "$name")
  [ -n "$path" ] || { echo "$name isn't installed, and the app takes a copy along"; exit 1; }
  opened+=("$path")
done
# The C library and the graphics driver have to be the system's own.
system_own='^(ld-linux.*|lib(c|m|dl|rt|pthread|resolv|util|gcc_s|stdc\+\+|GL|EGL|GLX|GLdispatch|OpenGL))\.so'
ldd "$app/usr/bin/nuvio-max" "$app/usr/lib/libmpv.so.2" "${opened[@]}" | awk '$2 == "=>" && $3 ~ /^\// {print $1, $3}' | sort -u |
  grep -vE "$system_own" |
  while read -r name path; do [ -e "$app/usr/lib/$name" ] || [ -e "$app/usr/lib/spare/$name" ] || spare "$name" "$path"; done
for path in "${opened[@]}"; do
  name=${path##*/}
  [ -e "$app/usr/lib/$name" ] || [ -e "$app/usr/lib/spare/$name" ] || spare "$name" "$path"
done
# Nothing else may be needed from the system.
find "$app/usr" -type f \( -name '*.so*' -o -path '*/bin/*' \) -exec objdump -p {} + | awk '/NEEDED/ {print $2}' | sort -u |
  grep -vE "$system_own" | while read -r name; do
  [ -n "$(find "$app/usr/lib" -name "$name" -print -quit)" ] || { echo "$name is needed, but not in the app"; exit 1; }
done
rm -f "$app/AppRun"
"$here/pack/usenet.sh" linux "$app/usr/bin/nuvio-usenet"
install -m755 "$here/pack/AppRun" "$app/AppRun"
mkdir -p "$app/usr/share/licenses/nuvio-max"
cp "$here/../../../LICENSE" "$app/usr/share/licenses/nuvio-max/"
cp "$here/ui/fonts/LICENSES.txt" "$app/usr/share/licenses/nuvio-max/fonts.txt"
cp "$here/pack/ai-license.txt" "$app/usr/share/licenses/nuvio-max/ai.txt"
cp "$here/pack/plugins-license.txt" "$app/usr/share/licenses/nuvio-max/plugins.txt"
cp "$here/pack/usenet-license.txt" "$app/usr/share/licenses/nuvio-max/usenet.txt"
# The website can't hold files over 100 MiB, so it is packed as small as it gets.
small=()
for option in -Xcompression-level 22 -b 1M; do small+=(--mksquashfs-opt "$option"); done
ARCH=$arch "$work/appimagetool" --runtime-file "$tools/runtime-$arch" "${small[@]}" "$app" "$out/NUVIO-MAX-$arch.AppImage" >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }
ls -lh "$out/NUVIO-MAX-$arch.AppImage"
