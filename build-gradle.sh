#!/bin/bash
# Airvia Gradle build entry point (build.sh is the manual release-gate build): a thin wrapper around Gradle that finds a JDK 17+
# and the Android SDK for you.
#   ./build-gradle.sh                run unit tests, then build app/build/outputs/apk/release/app-release.apk
#   OUT=~/Desktop/a.apk ./build-gradle.sh   also copy the APK there
# Release signing: export AIRVIA_KEYSTORE, AIRVIA_KEYSTORE_PASSWORD, AIRVIA_KEY_ALIAS
# (and optionally AIRVIA_KEY_PASSWORD); without them the APK is unsigned.
# Overrides: export JAVA_HOME and/or ANDROID_HOME first. Anything else
# (e.g. `./gradlew assembleDebug`) can be run with ./gradlew directly.
set -euo pipefail
cd "$(dirname "$0")"

_jdk_ok() { [ -x "$1/bin/java" ] && [ -x "$1/bin/javac" ]; }
if [ -z "${JAVA_HOME:-}" ] || ! _jdk_ok "$JAVA_HOME"; then
  JAVA_HOME=""
  _c=()
  [ -x /usr/libexec/java_home ] && _c+=("$(/usr/libexec/java_home -v 17 2>/dev/null || true)")
  for d in /opt/homebrew/opt/openjdk@17 /usr/local/opt/openjdk@17 \
           /usr/lib/jvm/*17* /usr/lib/jvm/*21* "$HOME"/.sdkman/candidates/java/current; do _c+=("$d"); done
  for d in "${_c[@]}"; do [ -n "$d" ] && _jdk_ok "$d" && { JAVA_HOME="$d"; break; }; done
  [ -n "$JAVA_HOME" ] || { echo "ERROR: no JDK 17+ found. Install one (macOS: brew install openjdk@17) or export JAVA_HOME." >&2; exit 1; }
fi
export JAVA_HOME

if [ -z "${ANDROID_HOME:-}" ] && [ -z "${ANDROID_SDK_ROOT:-}" ] && [ ! -f local.properties ]; then
  for d in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" "$HOME/android-sdk"; do
    [ -d "$d/platforms" ] && { export ANDROID_HOME="$d"; break; }
  done
  [ -n "${ANDROID_HOME:-}" ] || { echo "ERROR: Android SDK not found. Export ANDROID_HOME (needs platforms;android-34, build-tools;34.0.0)." >&2; exit 1; }
fi

./gradlew --console=plain testDebugUnitTest assembleRelease

APK=app/build/outputs/apk/release/app-release.apk
[ -f "$APK" ] || APK=app/build/outputs/apk/release/app-release-unsigned.apk
if [ -n "${OUT:-}" ]; then
  mkdir -p "$(dirname "$OUT")"
  cp "$APK" "$OUT"
  APK="$OUT"
fi
echo "=== Airvia APK ready ==="
ls -lh "$APK"
if command -v sha256sum >/dev/null 2>&1; then sha256sum "$APK"; else shasum -a 256 "$APK"; fi
