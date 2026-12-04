#!/usr/bin/env bash
# Put sherpa-onnx's native library where the speech module's build expects it:
#   speech/src/main/jniLibs/arm64-v8a/libsherpa-onnx-jni.so   (25 MB, not in git)
#
# Usage (Git Bash, from anywhere):
#   scripts/get-sherpa-onnx.sh                   download the release archive from GitHub (36 MB)
#   scripts/get-sherpa-onnx.sh <archive.tar.bz2> use a copy you already downloaded
#
# Both the archive and the extracted library must match speech/sherpa-onnx.sha256,
# or nothing is installed.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SUMS="$ROOT/speech/sherpa-onnx.sha256"
ARCHIVE=sherpa-onnx-v2.0.3-android-static-link-onnxruntime.tar.bz2
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/$ARCHIVE"
MEMBER=./jniLibs/arm64-v8a/libsherpa-onnx-jni.so
TARGET=src/main/jniLibs/arm64-v8a/libsherpa-onnx-jni.so   # relative to speech/

# Work inside speech/build/ (ignored by git, wiped by ./gradlew clean).
WORK="$ROOT/speech/build/sherpa-onnx-download"
rm -rf "$WORK" && mkdir -p "$WORK"
trap 'rm -rf "$WORK"' EXIT

if [ $# -ge 1 ]; then
  cp "$1" "$WORK/$ARCHIVE"
else
  # curl, not Java: on this PC's network Java downloads from GitHub time out.
  curl -fL --retry 3 -o "$WORK/$ARCHIVE" "$URL"
fi

echo "Checking the archive..."
(cd "$WORK" && grep "  $ARCHIVE\$" "$SUMS" | sha256sum -c -)

# Take only the 64-bit ARM library out of the archive. --force-local: a path
# like C:/... is a local file, not a remote "host:file" (a GNU tar quirk).
tar --force-local -xjf "$WORK/$ARCHIVE" -C "$WORK" "$MEMBER"
mkdir -p "$ROOT/speech/$(dirname "$TARGET")"
cp "$WORK/$MEMBER" "$ROOT/speech/$TARGET"

echo "Checking the library..."
(cd "$ROOT/speech" && grep "  $TARGET\$" "$SUMS" | sha256sum -c -)
echo "Done: speech/$TARGET"
