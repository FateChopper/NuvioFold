#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
# Resolve platform names against the test doubles. Keep every line of controller logic.
sed '/^import /d' ../android/AdaptiveRefresh.kt > "$work/AdaptiveRefresh.kt"
kotlinc "$work/AdaptiveRefresh.kt" RefreshTest.kt -include-runtime -d "$work/motion.jar"
java -jar "$work/motion.jar"
