#!/bin/bash
# Airvia build environment: finds (or downloads) every tool the manual build
# needs, so the build runs on any macOS / Linux machine. Sourced by
# build.sh and manual_build.sh; every value can be overridden by exporting
# the variable first.
#
#   JAVA_HOME        JDK 17+          (auto: java_home, Homebrew, /usr/lib/jvm, PATH)
#   ANDROID_SDK      Android SDK root (auto: ANDROID_HOME, ~/Library/Android/sdk, ~/Android/Sdk, ~/android-sdk)
#   BUILD_TOOLS_VER  build-tools dir  (auto: 34.0.0, else the newest installed)
#   PLATFORM_VER     platforms/android-N (auto: 34, else the newest installed)
#   TOOLS_DIR        Kotlin compiler + plugins cache (default: <repo>/.tools, downloaded on first run)
#   KEYSTORE         signing keystore (default: ~/.android/debug.keystore, created if missing)

_envdie() { echo "ERROR: $*" >&2; exit 1; }

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export PROJECT="${PROJECT:-$(cd "$SCRIPT_DIR/.." && pwd)}"
case "$PROJECT" in *" "*) _envdie "project path contains spaces: $PROJECT (the build script does not quote paths)";; esac
LIBS="$PROJECT/libs"
BUILD="$PROJECT/build-manual"
KOTLIN_VER=2.1.0

# ---- JDK -------------------------------------------------------------
_jdk_ok() { [ -x "$1/bin/java" ] && [ -x "$1/bin/javac" ] && [ -x "$1/bin/jar" ]; }
if [ -z "${JAVA_HOME:-}" ] || ! _jdk_ok "$JAVA_HOME"; then
  JAVA_HOME=""
  _cands=()
  [ -x /usr/libexec/java_home ] && _cands+=("$(/usr/libexec/java_home -v 17 2>/dev/null || true)")
  for d in /opt/homebrew/opt/openjdk@17 /usr/local/opt/openjdk@17 \
           /usr/lib/jvm/*17* /usr/lib/jvm/*21* "$HOME"/.sdkman/candidates/java/current; do
    _cands+=("$d")
  done
  if command -v javac >/dev/null 2>&1; then
    _cands+=("$(dirname "$(dirname "$(readlink -f "$(command -v javac)" 2>/dev/null || command -v javac)")")")
  fi
  for d in "${_cands[@]}"; do
    [ -n "$d" ] && _jdk_ok "$d" && { JAVA_HOME="$d"; break; }
  done
  [ -n "$JAVA_HOME" ] || _envdie "no JDK 17+ found. Install one (macOS: brew install openjdk@17; Debian/Ubuntu: apt install openjdk-17-jdk) or export JAVA_HOME."
fi
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"

# ---- Android SDK -----------------------------------------------------
if [ -z "${ANDROID_SDK:-}" ]; then
  for d in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk" \
           "$HOME/Android/Sdk" "$HOME/android-sdk"; do
    [ -n "$d" ] && [ -d "$d/build-tools" ] && [ -d "$d/platforms" ] && { ANDROID_SDK="$d"; break; }
  done
fi
[ -n "${ANDROID_SDK:-}" ] || _envdie "Android SDK not found. Export ANDROID_HOME, or install it:
  sdkmanager 'platforms;android-34' 'build-tools;34.0.0'"

_newest() { ls -1 "$1" 2>/dev/null | sort -V | tail -1; }
BUILD_TOOLS_VER="${BUILD_TOOLS_VER:-}"
if [ -z "$BUILD_TOOLS_VER" ]; then
  if [ -d "$ANDROID_SDK/build-tools/34.0.0" ]; then BUILD_TOOLS_VER=34.0.0
  else BUILD_TOOLS_VER="$(_newest "$ANDROID_SDK/build-tools")"; fi
fi
BUILD_TOOLS="$ANDROID_SDK/build-tools/$BUILD_TOOLS_VER"
[ -x "$BUILD_TOOLS/aapt2" ] || _envdie "aapt2 not found in $BUILD_TOOLS (sdkmanager 'build-tools;34.0.0')"

PLATFORM_VER="${PLATFORM_VER:-}"
if [ -z "$PLATFORM_VER" ]; then
  if [ -d "$ANDROID_SDK/platforms/android-34" ]; then PLATFORM_VER=android-34
  else PLATFORM_VER="$(_newest "$ANDROID_SDK/platforms")"; fi
fi
PLATFORM="$ANDROID_SDK/platforms/$PLATFORM_VER/android.jar"
[ -f "$PLATFORM" ] || _envdie "android.jar not found: $PLATFORM (sdkmanager 'platforms;android-34')"

# ---- Kotlin compiler, Compose + serialization plugins ----------------
# Reuses an existing install (the layout the old script used) when present,
# otherwise downloads into $TOOLS_DIR on first run.
TOOLS_DIR="${TOOLS_DIR:-$PROJECT/.tools}"
K2_LIB=""; EMBED_JAR=""; COMPOSE_PLUGIN=""
for base in "$HOME/kotlinc/kotlin-$KOTLIN_VER/kotlinc" "$TOOLS_DIR/kotlinc"; do
  [ -f "$base/lib/kotlin-stdlib.jar" ] && { K2_LIB="$base/lib"; break; }
done
for f in "$HOME/kplugins/embed/kotlin-compiler-embeddable-$KOTLIN_VER.jar" \
         "$TOOLS_DIR/kotlin-compiler-embeddable-$KOTLIN_VER.jar"; do
  [ -f "$f" ] && { EMBED_JAR="$f"; break; }
done
for f in "$HOME/kplugins/kotlin-compose-compiler-plugin-embeddable-$KOTLIN_VER.jar" \
         "$TOOLS_DIR/kotlin-compose-compiler-plugin-embeddable-$KOTLIN_VER.jar"; do
  [ -f "$f" ] && { COMPOSE_PLUGIN="$f"; break; }
done

_fetch() { # url dest
  mkdir -p "$(dirname "$2")"
  echo "  downloading $(basename "$2")"
  curl -fL --retry 3 -s -o "$2.part" "$1" && mv "$2.part" "$2" || _envdie "download failed: $1"
}
MAVEN=https://repo1.maven.org/maven2/org/jetbrains/kotlin
if [ -z "$K2_LIB" ]; then
  echo "=== Fetching Kotlin $KOTLIN_VER compiler into $TOOLS_DIR ==="
  command -v unzip >/dev/null || _envdie "unzip is required"
  _fetch "https://github.com/JetBrains/kotlin/releases/download/v$KOTLIN_VER/kotlin-compiler-$KOTLIN_VER.zip" "$TOOLS_DIR/kotlin-compiler.zip"
  unzip -q -o "$TOOLS_DIR/kotlin-compiler.zip" -d "$TOOLS_DIR" && rm -f "$TOOLS_DIR/kotlin-compiler.zip"
  K2_LIB="$TOOLS_DIR/kotlinc/lib"
fi
if [ -z "$EMBED_JAR" ]; then
  EMBED_JAR="$TOOLS_DIR/kotlin-compiler-embeddable-$KOTLIN_VER.jar"
  _fetch "$MAVEN/kotlin-compiler-embeddable/$KOTLIN_VER/kotlin-compiler-embeddable-$KOTLIN_VER.jar" "$EMBED_JAR"
fi
if [ -z "$COMPOSE_PLUGIN" ]; then
  COMPOSE_PLUGIN="$TOOLS_DIR/kotlin-compose-compiler-plugin-embeddable-$KOTLIN_VER.jar"
  _fetch "$MAVEN/kotlin-compose-compiler-plugin-embeddable/$KOTLIN_VER/kotlin-compose-compiler-plugin-embeddable-$KOTLIN_VER.jar" "$COMPOSE_PLUGIN"
fi
SERIAL_PLUGIN="$K2_LIB/kotlin-serialization-compiler-plugin.jar"
[ -f "$SERIAL_PLUGIN" ] || _envdie "serialization plugin missing: $SERIAL_PLUGIN"

RUNCP="$EMBED_JAR:$K2_LIB/kotlin-stdlib.jar:$K2_LIB/kotlinx-coroutines-core-jvm.jar:$K2_LIB/trove4j.jar:$K2_LIB/annotations-13.0.jar:$K2_LIB/kotlin-reflect.jar:$K2_LIB/kotlin-script-runtime.jar"
KOTLINC="$JAVA_HOME/bin/java -cp $RUNCP org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"

# ---- Signing key -----------------------------------------------------
KEYSTORE="${KEYSTORE:-$HOME/.android/debug.keystore}"

# ---- Misc ------------------------------------------------------------
for t in python3 unzip curl; do command -v $t >/dev/null || _envdie "$t is required"; done
export BUILD LIBS ANDROID_SDK BUILD_TOOLS PLATFORM K2_LIB EMBED_JAR COMPOSE_PLUGIN SERIAL_PLUGIN RUNCP KOTLINC KEYSTORE
echo "env: JAVA_HOME=$JAVA_HOME"
echo "env: ANDROID_SDK=$ANDROID_SDK (build-tools $BUILD_TOOLS_VER, $PLATFORM_VER)"
echo "env: KEYSTORE=$KEYSTORE"
