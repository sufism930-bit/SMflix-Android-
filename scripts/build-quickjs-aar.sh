#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SOURCE_COMMIT="5ca16cef3ba84d48026a378c571bfce57fec621d"
BUILD_ROOT="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/smflix-quickjs-build"
SOURCE_DIR="$BUILD_ROOT/quickjs-java"
rm -rf "$BUILD_ROOT"
mkdir -p "$BUILD_ROOT"
git clone --filter=blob:none https://github.com/ccappoo/quickjs-java.git "$SOURCE_DIR"
git -C "$SOURCE_DIR" checkout --detach "$SOURCE_COMMIT"
git -C "$SOURCE_DIR" submodule update --init --recursive
python3 "$ROOT/scripts/patch-quickjs-source.py" "$SOURCE_DIR"
chmod +x "$SOURCE_DIR/gradlew"
(cd "$SOURCE_DIR" && ./gradlew --no-daemon :quickjs:android:assembleRelease)
AAR="$(find "$SOURCE_DIR/quickjs/android/build/outputs/aar" -maxdepth 1 -type f -name '*.aar' | head -n 1)"
test -n "$AAR" && test -s "$AAR"
mkdir -p "$ROOT/app/libs"
cp "$AAR" "$ROOT/app/libs/quickjs-android-patched.aar"
