#!/usr/bin/env bash
# Builds the Windows installer and the portable zip, on Linux.
# Needs mingw-w64, cmake, libclang, nsis, p7zip-full, zip, git and Go 1.27, and the Rust target x86_64-pc-windows-gnu.
# Usage: pack/windows.sh OUTPUT_FOLDER      MPV_DLL can name a libmpv-2.dll that is already here.
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
out=$(mkdir -p "$1" && cd "$1" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mpv=mpv-dev-x86_64-20261108-git-55d3feb45c.7z
mpv_sum=cd99c0f06abd0090a4d216f24755aefa2d7cc594b623959dce961dc52333cd46
app="$work/NUVIO MAX"
mkdir -p "$app"
if [ -z "${MPV_DLL:-}" ]; then
  curl -sSfL --retry 4 -o "$work/mpv.7z" "https://downloads.sourceforge.net/project/mpv-player-windows/libmpv/$mpv"
  7z e -y -o"$work" "$work/mpv.7z" libmpv-2.dll >/dev/null
  MPV_DLL="$work/libmpv-2.dll"
fi
echo "$mpv_sum  $MPV_DLL" | sha256sum -c --quiet
(cd "$here" && CARGO_PROFILE_RELEASE_STRIP=none cargo build --release --bin nuvio-max --target x86_64-pc-windows-gnu)
exe="${CARGO_TARGET_DIR:-$here/../../target}/x86_64-pc-windows-gnu/release/nuvio-max.exe"
python3 "$here/dev/check-exe.py" "$exe"
x86_64-w64-mingw32-strip -o "$app/NUVIO MAX.exe" "$exe"
# With function names, for finding out where the app stopped.
[ -z "${SYMBOLS:-}" ] || install -D "$exe" "$SYMBOLS/nuvio-max.exe"
cp "$MPV_DLL" "$app/libmpv-2.dll"
"$here/pack/usenet.sh" windows "$app/nuvio-usenet.exe"
# It opens the web view of Windows, for the pages of YouTube, Twitch and Kick. The program doesn't start without it.
loader=$(find "$(dirname "$exe")/build" -path '*webview2-com-sys*/x64/WebView2Loader.dll' | head -1)
cp "$loader" "$app/WebView2Loader.dll"
cp "$here/pack/webview2-license.txt" "$app/WebView2 license.txt"
# libmpv opens only where vulkan-1.dll is. Its stand-in has to know every function that libmpv names.
mkdir -p "$app/spare"
x86_64-w64-mingw32-gcc -O2 -Wall -Werror -shared -nostdlib -s -Wl,-e,0 -o "$app/spare/vulkan-1.dll" "$here/pack/no-vulkan.c"
x86_64-w64-mingw32-objdump -p "$MPV_DLL" | grep -oE '\bvk[A-Z][A-Za-z0-9]+$' | sort -u |
  while read -r name; do grep -q "\b$name(" "$here/pack/no-vulkan.c" || { echo "no-vulkan.c lacks $name"; exit 1; }; done
cp "$here/../../../LICENSE" "$app/LICENSE.txt"
cp "$here/ui/fonts/LICENSES.txt" "$app/Font licenses.txt"
cp "$here/pack/ai-license.txt" "$app/AI license.txt"
cp "$here/pack/plugins-license.txt" "$app/Plugins license.txt"
cp "$here/pack/usenet-license.txt" "$app/Usenet license.txt"
(cd "$work" && rm -f "$out/NUVIO-MAX-windows-portable.zip" && zip -qr "$out/NUVIO-MAX-windows-portable.zip" "NUVIO MAX")
version=$(sed -n 's/^version = "\(.*\)"/\1/p' "$here/Cargo.toml" | head -1)
makensis -V2 "-DAPP=$app" "-DVERSION=$version" "-DICON=$here/pack/icons/icon.ico" "-DOUT=$out/NUVIO-MAX-windows-setup.exe" "$here/pack/windows.nsi"
ls -lh "$out"/NUVIO-MAX-windows-*
