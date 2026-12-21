#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Emulation only. Keep all test media, keys and APKs out of release builds.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
test "${GITHUB_REF_NAME:-}" = glass-playback
test -n "${RUNNER_TEMP:-}"
bash tools/test_movie.sh "$RUNNER_TEMP/movie"
# Reuse the Android build with its temporary x86 key. Do not create an
# installable ARM64, call the offline signer or publish anything.
python3 - <<'PY'
from pathlib import Path
p = Path('android/build-nuvio.sh')
s = p.read_text()
s = s.replace('python3 prepare-nuvio.py mobile','''python3 prepare-nuvio.py mobile
python3 ../tools/prepare_playback.py mobile "$RUNNER_TEMP/movie/moonrise.mkv"
sed -i 's/include("arm64-v8a", "x86_64")/include("x86_64")/' mobile/androidApp/build.gradle.kts''')
s = s[:s.index('# Include the corresponding source')] + s[s.index('tmp=$(mktemp -d)'):]
s = s.replace('for abi in arm64-v8a x86_64;', 'for abi in x86_64;')
s = s[:s.index('(cd ../output && sha256sum')]
assert 'prepare_playback.py' in s and 'for abi in x86_64;' in s
Path('android/preview-build.sh').write_text(s)
PY
bash android/preview-build.sh
