#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
# Resolve platform names against the test doubles. Keep every line of controller logic.
for name in AdaptiveRefresh FoldEffects; do
    sed '/^import /d' "../android/$name.kt" > "$work/$name.kt"
done
kotlinc "$work"/*.kt ../android/EffectsPolicy.kt RefreshTest.kt EffectsTest.kt -include-runtime -d "$work/motion.jar"
java -cp "$work/motion.jar" com.nuvio.app.EffectsTestKt
java -cp "$work/motion.jar" com.nuvio.app.RefreshTestKt
