#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
folder="${1:?supply output folder}"
mkdir -p "$folder"
python3 "$(dirname "$0")/moonrise.py" "$folder/lake.mp4"
python3 - "$folder/en.srt" <<'PY'
from pathlib import Path
import sys
lines = ["The cabin lights are still on.", "We made it before moonrise.", "The lake is quieter at night.", "Look at the light on the water."]
def ts(seconds):
    return f"00:{seconds//60:02d}:{seconds%60:02d}"
Path(sys.argv[1]).write_text(''.join(f'{k+1}\n{ts(6*k)},000 --> {ts(6*k+6)},000\n{lines[k % len(lines)]}\n\n' for k in range(24)))
PY
ffmpeg -hide_banner -loglevel error -y -i "$folder/lake.mp4" -frames:v 1 "$folder/lake.png"
{
  echo ';FFMETADATA1'
  for i in {0..11}; do
    printf '[CHAPTER]\nTIMEBASE=1/1000\nSTART=%s\nEND=%s\ntitle=Lake %s\n' "$((i*12000))" "$(((i+1)*12000))" "$i"
  done
} > "$folder/chapters.txt"
ffmpeg -hide_banner -loglevel error -y -stream_loop 11 -i "$folder/lake.mp4" \
  -f lavfi -i anullsrc=channel_layout=stereo:sample_rate=44100 -i "$folder/en.srt" \
  -f ffmetadata -i "$folder/chapters.txt" -map_chapters 3 -map 0:v -map 1:a -map 2:s -c:v copy -c:a aac -b:a 64k -c:s srt -t 144 \
  -metadata:s:a:0 language=eng -metadata:s:s:0 language=eng -disposition:s:0 default "$folder/moonrise.mkv"
ffprobe -v error -show_entries stream=codec_name:format=duration -of compact "$folder/moonrise.mkv"
