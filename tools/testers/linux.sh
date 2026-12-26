#!/usr/bin/env bash
# Makes a fresh Linux system into one with a desktop, and starts the tester there.
# Usage: linux.sh NAME FOLDER_FOR_RESULTS     Runs as root in the system's own container. DESKTOP=wayland uses sway instead of X11.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
. /etc/os-release
# The second half of each list is what every desktop system has already and a bare container hasn't:
# Mesa, PipeWire, the letters and the key maps.
case "$ID" in
  ubuntu | debian | linuxmint)
    export DEBIAN_FRONTEND=noninteractive
    apt-get update -qq
    apt-get install -y -qq --no-install-recommends python3 python3-pil xvfb openbox xdotool imagemagick sway wtype grim foot \
      ca-certificates dbus fonts-dejavu-core libegl1 libgl1 libgl1-mesa-dri libgles2 libxkbcommon-x11-0 libxcursor1 libxi6 xkb-data \
      libpulse0 libgbm1 libharfbuzz0b libfribidi0 \
      $(apt-cache pkgnames | grep -xE 'libasound2(t64)?' | sort | tail -1) $(apt-cache pkgnames | grep -xE 'libpipewire-0.3-0(t64)?' | head -1) >/dev/null
    ;;
  fedora)
    dnf install -y -q python3 python3-pillow xorg-x11-server-Xvfb openbox xdotool ImageMagick sway wtype grim findutils \
      dbus-daemon dejavu-sans-fonts mesa-dri-drivers mesa-libEGL mesa-libGL libglvnd-gles libxkbcommon-x11 libXcursor libXi \
      pipewire-libs pulseaudio-libs xkeyboard-config >/dev/null
    ;;
  arch)
    pacman -Syu --noconfirm --needed python python-pillow xorg-server-xvfb xorg-xrandr openbox xdotool imagemagick sway wtype grim \
      dbus ttf-dejavu mesa libglvnd libxkbcommon-x11 libxcursor libxi libpipewire libpulse xkeyboard-config >/dev/null
    ;;
  opensuse*)
    zypper -q -n install python3 python3-Pillow xorg-x11-server-Xvfb openbox xdotool ImageMagick sway wtype grim \
      dbus-1-daemon dejavu-fonts Mesa Mesa-dri Mesa-libEGL1 Mesa-libGL1 libxkbcommon-x11-0 libXcursor1 libXi6 \
      libpipewire-0_3-0 libpulse0 xkeyboard-config >/dev/null
    ;;
  *) echo "Nobody has written down what $ID needs yet" >&2; exit 2 ;;
esac

export LIBGL_ALWAYS_SOFTWARE=1 XDG_RUNTIME_DIR=/tmp/runtime
# Sway asks for a right that containers don't give, and works without it.
setcap -r "$(command -v sway)" 2>/dev/null || cp "$(command -v sway)" /usr/local/bin/sway
mkdir -pm700 "$XDG_RUNTIME_DIR"
if [ "${DESKTOP:-x11}" = wayland ]; then
  export WLR_BACKENDS=headless WLR_RENDERER=pixman WLR_LIBINPUT_NO_DEVICES=1
  printf 'output * resolution 1366x768\ndefault_border none\nfor_window [title=".*"] floating enable\n' >/tmp/sway
  "$([ -x /usr/local/bin/sway ] && echo /usr/local/bin/sway || command -v sway)" --unsupported-gpu -c /tmp/sway >/tmp/sway.log 2>&1 &
  for _ in $(seq 50); do ls "$XDG_RUNTIME_DIR"/sway-ipc.*.sock >/dev/null 2>&1 && break; sleep 0.2; done
  SWAYSOCK=$(ls "$XDG_RUNTIME_DIR"/sway-ipc.*.sock) || { cat /tmp/sway.log; exit 1; }
  WAYLAND_DISPLAY=$(basename "$(ls "$XDG_RUNTIME_DIR"/wayland-? | head -1)")
  export SWAYSOCK WAYLAND_DISPLAY
  unset DISPLAY
else
  Xvfb :9 -screen 0 1366x768x24 >/dev/null 2>&1 &
  export DISPLAY=:9
  sleep 2
  # Arch's Xvfb tells apps that this screen is 1280x1024, and they size their window for that.
  if command -v xrandr >/dev/null && xrandr | grep -q ' 1280x1024+0+0'; then
    output=$(xrandr | awk '/ connected/ {print $1; exit}')
    xrandr --newmode small 85.25 1366 1368 1376 1792 768 771 781 798
    xrandr --addmode "$output" small
    xrandr --output "$output" --mode small
  fi
  openbox >/dev/null 2>&1 &
  sleep 1
fi
screens() { ! command -v xrandr >/dev/null || [ -z "${DISPLAY:-}" ] || xrandr | head -12; }
screens
code=0
dbus-run-session -- python3 "$here/desktop.py" "$1" "$2" || code=$?
screens
exit $code
