#!/usr/bin/env bash
# Builds the video engine for the AppImage: libmpv with FFmpeg and libxml2 inside.
# It plays everything the system's own packages play, but leaves out what only makes videos and
# speech, which would be a quarter of the app.
# Usage: pack/engine.sh OUTPUT_FOLDER   (writes libmpv.so.2 there)
# Needs on Ubuntu 24.04: meson nasm libass-dev libplacebo-dev libdav1d-dev libgnutls28-dev
#   libsrt-gnutls-dev libzvbi-dev libffmpeg-nvenc-dev libva-dev libvdpau-dev libdrm-dev libgbm-dev
#   libegl-dev liblcms2-dev libuchardet-dev libpulse-dev libpipewire-0.3-dev libasound2-dev
#   libx11-dev libxext-dev libxpresent-dev libxrandr-dev libxss-dev libxinerama-dev libxfixes-dev
#   libdisplay-info-dev libwayland-dev wayland-protocols libxkbcommon-dev liblzma-dev libbz2-dev
#   libvulkan-dev zlib1g-dev
set -euo pipefail
out=$(mkdir -p "$1" && cd "$1" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
prefix=$work/prefix
export PKG_CONFIG_PATH=$prefix/lib/pkgconfig
jobs=$(nproc)

get() { # repository tag sha256
  curl -sSfL --retry 4 -o "$work/file" "https://codeload.github.com/$1/tar.gz/refs/tags/$2"
  echo "$3  $work/file" | sha256sum -c --quiet
  mkdir "$work/${1##*/}" && tar xf "$work/file" -C "$work/${1##*/}" --strip-components 1
}
get GNOME/libxml2 v2.14.5 f52638e4d67135c49f676d1c8fcc4f9f35afb7ec9bfb4aee743e2e86d56e006b
get FFmpeg/FFmpeg n8.1.4 accaca88bdcfa2ee534ab8fbd49c8d6ec204067f203e4113e02dc9c8cb8446b0
get mpv-player/mpv v0.41.0 ee21092a5ee427353392360929dc64645c54479aefdb5babc5cfbb5fad626209

# For DASH streams.
cd "$work/libxml2"
meson setup b --prefix "$prefix" --libdir lib --buildtype release -Ddefault_library=static -Db_staticpic=true \
  -Dminimum=true -Dreader=enabled -Doutput=enabled -Dwriter=enabled -Dpush=enabled -Dsax1=enabled -Dxpath=enabled >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }
ninja -C b install >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }

cd "$work/FFmpeg"
./configure --prefix="$prefix" --enable-gpl --enable-version3 --enable-pic --enable-static --disable-shared \
  --disable-programs --disable-doc --disable-debug --disable-autodetect --disable-avdevice \
  --enable-gnutls --enable-libdav1d --enable-libxml2 --enable-libsrt --enable-libzvbi \
  --enable-zlib --enable-bzlib --enable-lzma --enable-iconv \
  --enable-vaapi --enable-vdpau --enable-libdrm --enable-ffnvcodec --enable-nvdec --enable-cuvid \
  >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }
make -j"$jobs" install >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }

cd "$work/mpv"
meson setup b --buildtype release -Dprefer_static=false -Dlibmpv=true -Dcplayer=false -Dauto_features=disabled \
  -Dgpl=true -Diconv=enabled -Dzlib=enabled -Dlcms2=enabled -Duchardet=enabled \
  -Dalsa=enabled -Dpulse=enabled -Dpipewire=enabled \
  -Dgl=enabled -Dplain-gl=enabled -Degl=enabled -Dx11=enabled -Dgl-x11=enabled -Degl-x11=enabled \
  -Ddrm=enabled -Dgbm=enabled -Degl-drm=enabled -Dwayland=enabled -Degl-wayland=enabled \
  -Dvaapi=enabled -Dvaapi-drm=enabled -Dvaapi-x11=enabled -Dvaapi-wayland=enabled \
  -Dvdpau=enabled -Dvdpau-gl-x11=enabled -Dcuda-hwaccel=enabled -Dcuda-interop=enabled \
  >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }
ninja -C b >"$work/log" 2>&1 || { tail -30 "$work/log"; exit 1; }
strip --strip-unneeded -o "$out/libmpv.so.2" "$(readlink -f b/libmpv.so.2)"
ls -l "$out/libmpv.so.2"
