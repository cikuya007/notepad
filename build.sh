#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_TYPE="${BUILD_TYPE:-release}"
OUT_APK="${1:-${OUT_APK:-$ROOT_DIR/dist/notepad.apk}}"

case "$BUILD_TYPE" in
  release) BUILD_TYPE_CAP="Release" ;;
  debug)   BUILD_TYPE_CAP="Debug" ;;
  *)
    echo "Error: Unsupported BUILD_TYPE '$BUILD_TYPE'. Use: release or debug." >&2
    exit 1
    ;;
esac

# Locate Android SDK
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$SDK_ROOT" ]]; then
  for candidate in \
    "/opt/homebrew/share/android-commandlinetools" \
    "$HOME/Library/Android/sdk" \
    "$HOME/Android/Sdk"; do
    if [[ -d "$candidate" ]]; then
      SDK_ROOT="$candidate"
      break
    fi
  done
fi

if [[ -z "$SDK_ROOT" || ! -d "$SDK_ROOT" ]]; then
  echo "Error: Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT." >&2
  exit 1
fi

export ANDROID_HOME="$SDK_ROOT"
export ANDROID_SDK_ROOT="$SDK_ROOT"
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-$(ls -1d "$SDK_ROOT/build-tools/"* 2>/dev/null | sort -V | tail -n 1 || true)}"

# Pick Gradle wrapper if present, otherwise use system gradle
if [[ -x "$ROOT_DIR/gradlew" ]]; then
  GRADLE_CMD="$ROOT_DIR/gradlew"
elif command -v gradle >/dev/null 2>&1; then
  GRADLE_CMD="gradle"
else
  echo "Error: Neither './gradlew' nor 'gradle' in PATH was found. Install Gradle 9.4+." >&2
  exit 1
fi

if [[ "$BUILD_TYPE" == "release" && ! -f "$ROOT_DIR/keystore.properties" ]]; then
  echo "Error: keystore.properties not found. Create it for a signed release build, or run with BUILD_TYPE=debug." >&2
  exit 1
fi

cd "$ROOT_DIR"
"$GRADLE_CMD" --no-daemon "assemble${BUILD_TYPE_CAP}"

BUILT_APK="$ROOT_DIR/app/build/outputs/apk/${BUILD_TYPE}/app-${BUILD_TYPE}.apk"
if [[ ! -f "$BUILT_APK" ]]; then
  echo "Error: Expected APK not found at $BUILT_APK" >&2
  exit 1
fi

mkdir -p "$(dirname "$OUT_APK")"
cp -f "$BUILT_APK" "$OUT_APK"

if [[ -n "$BUILD_TOOLS" && -x "$BUILD_TOOLS/apksigner" ]]; then
  "$BUILD_TOOLS/apksigner" verify --print-certs "$OUT_APK"
fi
if [[ -n "$BUILD_TOOLS" && -x "$BUILD_TOOLS/zipalign" ]]; then
  "$BUILD_TOOLS/zipalign" -c -v 4 "$OUT_APK" | tail -n 3
fi

ls -lh "$OUT_APK"
echo "Build complete: $OUT_APK"
