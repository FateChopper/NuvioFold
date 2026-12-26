#!/usr/bin/env bash
# Builds the video engine for the Mac app: libmpv with FFmpeg and everything else it needs inside, for Apple silicon
# and Intel in one file. The versions are those of pack/engine.sh.
# Usage: pack/engine-mac.sh OUTPUT_FOLDER   (writes libmpv.dylib there)
# Needs a Mac with Xcode's tools and from Homebrew: ninja nasm pkgconf
set -euo pipefail
out=$(mkdir -p "$1" && cd "$1" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
export MACOSX_DEPLOYMENT_TARGET=${MACOSX_DEPLOYMENT_TARGET:-11.0}
jobs=$(sysctl -n hw.ncpu)

get() { # repository tag sha256
  curl -sSfL --retry 4 -o "$work/file" "https://codeload.github.com/$1/tar.gz/refs/tags/$2"
  echo "$3  $work/file" | shasum -a 256 -c - >/dev/null
  mkdir "$work/${1##*/}" && tar xf "$work/file" -C "$work/${1##*/}" --strip-components 1
}
get GNOME/libxml2 v2.14.5 f52638e4d67135c49f676d1c8fcc4f9f35afb7ec9bfb4aee743e2e86d56e006b
get videolan/dav1d 1.5.2 2fc0810b4cdf72784b3c107827ff10b1d83ec709a1ec1fbdbc6a932daf65ead6
get freetype/freetype VER-2-14-1 44bd69d1f0750603410cfd4f26f1c5523c5a3a087a2dfa8639b757dc7c6677be
get fribidi/fribidi v1.0.16 5a1d187a33daa58fcee2ad77f0eb9d136dd6fa4096239199ba31e850d397e8a8
get harfbuzz/harfbuzz 12.3.0 e93af4816128fc0a02d2e84106fdfe36a3fde01086b723be8f0656a65562ca9e
get libass/libass 0.17.4 c287d180d93dc9c9021872574b618ac49027e84cc90e1289318b1ee68bb42251
get fastfloat/fast_float v8.1.0 4bfabb5979716995090ce68dce83f88f99629bc17ae280eae79311c5340143e1
get KhronosGroup/Vulkan-Headers v1.4.335 8ee39bee575bdccc1ecacd0bdb26f181841de35d7409a3eca468c6b622daa2f1
get haasn/libplacebo v7.351.0 716954501d9b76e6906fddda66febc5886493d0673dd265ec1e6e52f4e5cd7c6
get FFmpeg/FFmpeg n8.1.4 accaca88bdcfa2ee534ab8fbd49c8d6ec204067f203e4113e02dc9c8cb8446b0
get mpv-player/mpv v0.41.0 ee21092a5ee427353392360929dc64645c54479aefdb5babc5cfbb5fad626209
for part in fast_float Vulkan-Headers; do
  rm -rf "$work/libplacebo/3rdparty/$part" && mv "$work/$part" "$work/libplacebo/3rdparty/$part"
done
# Tells which alphabet an old subtitle file is in. Built by the MPVKit project for both kinds of Mac.
curl -sSfL --retry 4 -o "$work/uchardet.zip" https://github.com/mpvkit/libuchardet-build/releases/download/0.0.8/Libuchardet.xcframework.zip
echo "ea4f548a230a755e059144657cc9e2ff563c1cdeae03974c38f8b6e1a40303fb  $work/uchardet.zip" | shasum -a 256 -c - >/dev/null
unzip -q "$work/uchardet.zip" -d "$work/uchardet"
uchardet=$(ls -d "$work"/uchardet/*/macos-*/Libuchardet.framework)

python3 -m venv "$work/python"
export PATH="$work/python/bin:$PATH"
pip -q install meson==1.9.1 glad2==2.0.8 jinja2==3.1.6 setuptools

try() { "$@" >"$work/log" 2>&1 || { echo "Failed: $*"; tail -60 "$work/log"; exit 1; }; }

build() ( # arm64 or x86_64
  kind=$1
  prefix=$work/$kind
  mkdir -p "$prefix/lib/pkgconfig" "$prefix/include"
  # Only what is built here, and nothing that happens to be on this Mac.
  export PKG_CONFIG_LIBDIR=$prefix/lib/pkgconfig
  family=$kind
  [ "$kind" = x86_64 ] || family=aarch64
  cat >"$prefix/machine" <<EOF
[binaries]
c = ['clang', '-arch', '$kind']
cpp = ['clang++', '-arch', '$kind']
objc = ['clang', '-arch', '$kind']
ar = 'ar'
strip = 'strip'
nasm = 'nasm'
pkg-config = ['pkg-config', '--static']
[host_machine]
system = 'darwin'
subsystem = 'macos'
kernel = 'xnu'
cpu_family = '$family'
cpu = '$family'
endian = 'little'
EOF
  add() { # folder options...
    local folder=$1
    shift
    cd "$work/$folder"
    try meson setup "b-$kind" --cross-file "$prefix/machine" --prefix "$prefix" --libdir lib --buildtype release \
      -Ddefault_library=static -Db_staticpic=true "$@"
    try ninja -C "b-$kind" install
  }

  cp "$uchardet/Libuchardet" "$prefix/lib/libuchardet.a" 2>/dev/null || cp "$uchardet/uchardet" "$prefix/lib/libuchardet.a"
  mkdir "$prefix/include/uchardet" && find "$uchardet/" -name 'uchardet.h' -exec cp {} "$prefix/include/uchardet/" \;
  printf 'Name: uchardet\nDescription: -\nVersion: 0.0.8\nLibs: -L%s/lib -luchardet -lc++\nCflags: -I%s/include/uchardet\n' "$prefix" "$prefix" >"$prefix/lib/pkgconfig/uchardet.pc"

  # For DASH streams.
  add libxml2 -Dminimum=true -Dreader=enabled -Doutput=enabled -Dwriter=enabled -Dpush=enabled -Dsax1=enabled -Dxpath=enabled
  add dav1d -Denable_tools=false -Denable_tests=false
  add freetype -Dauto_features=disabled
  add fribidi -Ddocs=false -Dbin=false -Dtests=false
  add harfbuzz -Dauto_features=disabled -Dfreetype=enabled -Dcoretext=enabled
  add libass -Dauto_features=disabled -Dcoretext=enabled -Dasm=enabled
  add libplacebo -Dauto_features=disabled -Dopengl=enabled -Dgl-proc-addr=disabled -Ddemos=false -Dtests=false

  mkdir "$work/FFmpeg/b-$kind" && cd "$work/FFmpeg/b-$kind"
  try ../configure --prefix="$prefix" --enable-gpl --enable-version3 --enable-pic --enable-static --disable-shared \
    --disable-programs --disable-doc --disable-debug --disable-autodetect --disable-avdevice \
    --enable-cross-compile --target-os=darwin --arch="$kind" --cc="clang -arch $kind" --pkg-config-flags=--static \
    --enable-securetransport --enable-libdav1d --enable-libxml2 --enable-zlib --enable-bzlib --enable-iconv \
    --enable-videotoolbox --enable-audiotoolbox
  try make -j"$jobs" install

  cd "$work/mpv"
  # What it does with the clipboard and the media keys is written in Swift, and the app does both itself.
  sed -i '' "s|'osdep/mac/app_bridge.m',|'osdep/mac/app_bridge.m')|; /'player\/clipboard\/clipboard-mac.m')/d" meson.build
  sed -i '' '/^#if HAVE_COCOA$/,/^#endif$/d' player/clipboard/clipboard.c player/main.c input/input.c
  try meson setup "b-$kind" --cross-file "$prefix/machine" --buildtype release -Db_lundef=true \
    "-Dc_link_args=-framework IOSurface" "-Dobjc_link_args=-framework IOSurface" -Dlibmpv=true \
    -Dcplayer=false -Dauto_features=disabled -Dgpl=true -Diconv=enabled -Dzlib=enabled -Duchardet=enabled \
    -Dcocoa=enabled -Dcoreaudio=enabled -Dgl=enabled -Dplain-gl=enabled -Dgl-cocoa=enabled -Dvideotoolbox-gl=enabled
  try ninja -C "b-$kind"
  strip -x -o "$work/$kind.dylib" "$(ls "b-$kind"/libmpv.*.dylib | head -1)"
)
build arm64
build x86_64
lipo -create -output "$out/libmpv.dylib" "$work/arm64.dylib" "$work/x86_64.dylib"
left=$(otool -L "$out/libmpv.dylib" | grep -E '^\s' | grep -vE '^\s+(/usr/lib|/System|.*libmpv)' || true)
[ -z "$left" ] || { echo "Not inside: $left"; exit 1; }
ls -l "$out/libmpv.dylib"
