#!/usr/bin/env bash
# Copy the speech models, and optionally test clips, from this PC into the
# private storage of "Trace dev" (app.trace.android.debug) over USB.
# Development only: the real Trace app will import models from a file instead
# (docs/DECISIONS.md). Never touches the real app, app.trace.android.
#
# Usage (Git Bash, phone connected with USB debugging on, Trace dev installed):
#   scripts/push-speech-models.sh <models folder> [clip.wav ...]
# e.g.
#   scripts/push-speech-models.sh ../../../speech-test/models ../../../speech-test/samples/combined-5-voices.wav
#
# <models folder> is laid out like speech-test/models: hinglish-swift/ and vad/.
# Clips must be 16 kHz mono 16-bit WAV; they land in files/speech-lab/ for the Speech lab.
#
# Each file travels PC -> /data/local/tmp/trace-speech-dev (a staging folder the
# adb shell user can write) -> `run-as` copies it into the app's own files/ folder
# (run-as works only for debug builds). The SHA-256 is checked at every hop, files
# already on the phone with the right SHA-256 are skipped, and the staging folder is
# deleted at the end.
set -euo pipefail
export MSYS_NO_PATHCONV=1   # stop Git Bash turning /data/... into C:/Program Files/Git/data/...
ADB="${ADB:-$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe}"
PKG=app.trace.android.debug
STAGE=/data/local/tmp/trace-speech-dev

if [ $# -lt 1 ]; then sed -n 2,20p "$0"; exit 1; fi
SRC=$1
shift

if ! "$ADB" shell pm path "$PKG" > /dev/null; then
  echo "Trace dev ($PKG) isn't installed. Install a debug build first: ./gradlew installDebug"
  exit 1
fi

"$ADB" shell "mkdir -p $STAGE && chmod 755 $STAGE"
trap '"$ADB" shell rm -rf "$STAGE"' EXIT

# push <file on PC> <path inside the app's files/ folder>
push() {
  local src=$1 dest=files/$2
  local want have staged
  want=$(sha256sum "$src" | cut -d' ' -f1)
  have=$("$ADB" shell "run-as $PKG sha256sum $dest 2>/dev/null" | cut -d' ' -f1 || true)
  if [ "$have" = "$want" ]; then
    echo "  up to date  $dest"
    return
  fi
  staged=$STAGE/$(basename "$dest")
  "$ADB" push "$src" "$staged" > /dev/null
  "$ADB" shell chmod 644 "$staged"   # readable by the app's own user, which run-as switches to
  [ "$("$ADB" shell sha256sum "$staged" | cut -d' ' -f1)" = "$want" ] || { echo "Checksum mismatch after push: $src"; exit 1; }
  # umask 077: new folders and files are readable by the app only, like files the app writes itself.
  "$ADB" shell "run-as $PKG sh -c 'umask 077 && mkdir -p $(dirname "$dest") && cp $staged $dest'"
  [ "$("$ADB" shell "run-as $PKG sha256sum $dest" | cut -d' ' -f1)" = "$want" ] || { echo "Checksum mismatch in app storage: $dest"; exit 1; }
  "$ADB" shell rm "$staged"
  echo "  copied      $dest  ($(du -h "$src" | cut -f1))"
}

echo "Models -> $PKG files/models/"
push "$SRC/hinglish-swift/encoder.int8.onnx" models/hinglish-swift/encoder.int8.onnx
push "$SRC/hinglish-swift/decoder.int8.onnx" models/hinglish-swift/decoder.int8.onnx
push "$SRC/hinglish-swift/tokens.txt"        models/hinglish-swift/tokens.txt
push "$SRC/vad/silero_vad.onnx"              models/silero-vad/silero_vad.onnx

if [ $# -gt 0 ]; then
  echo "Clips -> $PKG files/speech-lab/"
  for clip in "$@"; do
    push "$clip" "speech-lab/$(basename "$clip")"
  done
fi
echo "Done. Open \"Speech lab\" in Trace dev and tap Refresh."
