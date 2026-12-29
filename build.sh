#!/bin/bash
# Airvia build entry point. Works on any macOS / Linux machine:
#   ./build.sh                 build build-manual/apk/airvia.apk
#   OUT=~/Desktop/a.apk ./build.sh   also copy the APK there
# Tool locations are auto-detected (see scripts/env.sh for overrides).
#  1. Resolve + download the Compose dependency graph (first run only).
#  2. Manual Compose build (aapt2 -> kotlinc -> R -> d8 -> zipalign -> sign).
set -euo pipefail
cd "$(dirname "$0")"

if [ ! -f libs/resolved-artifacts.txt ]; then
  echo "=== Resolving dependencies (first run) ==="
  python3 scripts/download_deps.py
fi

bash scripts/manual_build.sh

APK=build-manual/apk/airvia.apk
if [ -n "${OUT:-}" ]; then
  mkdir -p "$(dirname "$OUT")"
  cp "$APK" "$OUT"
  APK="$OUT"
fi
echo "=== Airvia APK ready ==="
ls -lh "$APK"
if command -v sha256sum >/dev/null 2>&1; then sha256sum "$APK"; else shasum -a 256 "$APK"; fi
