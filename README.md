# Trace

**A fully on-device "second brain" for Android.** Notes, voice notes, Hindi conversation recording with speaker
labels, OCR on images, keyword and meaning-based search, "Ask your notes" with Gemma, conversation summaries, tasks
and reminders, a notification watcher, app lock and encrypted backups.

Nothing leaves the phone. The app has **no INTERNET permission**; the manifest strips it even if a library asks for
it. AI models are copied to the phone over USB and imported inside the app.

> Status: personal project, built and tested on a Pixel 9. Expect rough edges.

---

## Contents
- [Requirements](#requirements)
- [Set up the build environment](#set-up-the-build-environment)
- [Build](#build)
- [Install on a phone](#install-on-a-phone)
- [Add the AI models](#add-the-ai-models)
- [Project layout](#project-layout)
- [Development notes](#development-notes)

---

## Requirements

**Phone**
- Android 13 (API 33) or newer
- 64-bit ARM (arm64-v8a) only
- About 3 GB of free storage for all models. Gemma runs on the GPU; a recent flagship (Pixel 8/9 class) is
  recommended for "Ask your notes".

**PC**
| Tool | Version |
|---|---|
| JDK | 25 recommended |
| Android SDK | Platform 37 (compileSdk 37.1), Build-Tools, Platform-Tools (adb) |
| Gradle | 9.9.3, via the included wrapper (no install needed) |
| Android Gradle Plugin | 9.5.3 |
| Kotlin | 2.5.0 |
| Git Bash / any POSIX shell | to run `scripts/*.sh` on Windows |
| Python 3 | optional, for the install and test helper scripts |

No NDK is needed: the only native code is a prebuilt sherpa-onnx library.

## Set up the build environment

1. **Clone**
   ```sh
   git clone https://github.com/shubham95jha/Trace.git
   cd Trace
   ```

2. **Point Gradle at your Android SDK.** Create `local.properties` (gitignored) in the repo root:
   ```properties
   sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
   ```
   (macOS/Linux: `sdk.dir=/Users/<you>/Library/Android/sdk`.) Android Studio writes this file for you when you open
   the project.

3. **Fetch the sherpa-onnx native library** (speech recognition engine, 36 MB download, Apache-2.0):
   ```sh
   bash scripts/get-sherpa-onnx.sh
   ```
   It downloads `sherpa-onnx-v2.0.3-android-static-link-onnxruntime.tar.bz2` from the
   [sherpa-onnx v2.0.3 release](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.3), checks it against
   `speech/sherpa-onnx.sha256`, and extracts only `libsherpa-onnx-jni.so` into `speech/src/main/jniLibs/arm64-v8a/`.
   If the download is slow, download the archive yourself and pass its path:
   `bash scripts/get-sherpa-onnx.sh path/to/archive.tar.bz2`. The build re-checks the hash every time.

All other dependencies are pinned in `gradle/libs.versions.toml` and come from Maven on the first build. After that,
`--offline` builds work.

## Build

```sh
./gradlew assembleDebug          # Trace dev   (app.trace.android.debug)
./gradlew assembleRelease        # Trace       (app.trace.android)
./gradlew test                   # unit tests for all modules
```

| Build type | App id | Name on phone | Notes |
|---|---|---|---|
| `debug` | `app.trace.android.debug` | Trace dev | debug key, for development |
| `daily` | `app.trace.android.debug` | Trace dev | same id and key as debug, but shrunk with R8 like release |
| `release` | `app.trace.android` | Trace | R8 shrinking; signed only if a release key is configured |
| `trial` | `app.trace.android.trial` | Trace test | starts with made-up demo notes; safe to clear |

All three app ids can be installed side by side.

### Release signing (optional)
Without a key, `assembleRelease` produces an unsigned APK. To sign:
```powershell
powershell -File scripts/create-release-key.ps1
```
This creates a PKCS12 key store (alias `trace`) **outside the repo** and writes `trace.release.storeFile` and
`trace.release.storePassword` to your user-level `~/.gradle/gradle.properties`. Never commit keys or passwords.

## Install on a phone

1. Enable **Developer options → USB debugging** on the phone and connect it.
2. Install:
   ```sh
   adb install -r app/build/outputs/apk/release/app-release.apk     # or apk/debug/app-debug.apk
   ```
   Always use `-r` (upgrade). Uninstalling deletes the app's notes and imported models.

For day-to-day development, `python scripts/install-dev.py` installs the dev build safely: it refuses to downgrade,
waits if a call or recording is running, backs up and verifies the databases first, then upgrades with
`adb install -r` and checks the app still opens with its notes.

## Add the AI models

The app works without models (notes, keyword search, OCR, tasks). Each AI feature needs its model pack.

**How to import:**
1. Download the files below to your PC.
2. Copy them to the phone over USB (for example into `Download/`).
3. In Trace, open **Settings → Models**, pick the pack and select its files.

The app accepts a file only if its **size and SHA-256 match** the built-in catalogue exactly, so use these exact
versions. The catalogues are in [`ai/…/AiModels.kt`](ai/src/main/kotlin/app/trace/ai/AiModels.kt) and
[`speech/…/ModelCatalog.kt`](speech/src/main/kotlin/app/trace/speech/ModelCatalog.kt), and they list the expected
hashes.

### Ask your notes and smart search (LiteRT-LM)

| Feature | File | Size | Download |
|---|---|---|---|
| Ask your notes, summaries | `gemma-4-E2B-it.litertlm` | 2.59 GB | [litert-community/gemma-4-E2B-it-litert-lm](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) (commit `2e12bfd`) |
| Meaning-based search | `embeddinggemma-2-text-270m.litertlm` | 165 MB | [litert-community/embeddinggemma-2-text-270m-litert-lm](https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm) (commit `9be6e8b`) |

Gemma models are covered by Google's Gemma terms of use; read them on the model page before downloading.

### Speech (sherpa-onnx)

**Note mode** (voice notes, English/Hinglish):

| Pack folder | Files | Size | Download |
|---|---|---|---|
| `hinglish-swift/` | `encoder.int8.onnx`, `decoder.int8.onnx`, `tokens.txt` | 161 MB | see [sherpa-onnx pretrained models](https://k2-fsa.github.io/sherpa/onnx/pretrained_models/index.html); exact hashes in `ModelCatalog.kt` |
| `silero-vad/` | `silero_vad.onnx` | 0.6 MB | [silero_vad.onnx](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx) |

**Conversation mode** (Hindi recordings with speaker labels) needs `silero-vad/` plus:

| Pack folder | Files | Size | Download |
|---|---|---|---|
| `indicconformer-hi/` | `model.int8.onnx`, `tokens.txt` | 198 MB | sherpa-onnx export of AI4Bharat IndicConformer Hindi (`sherpa-onnx-indic-conformer-600m-ctc-hi-int8`) |
| `speaker-segmentation/` | `model.onnx` | 6 MB | [sherpa-onnx speaker segmentation models](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-segmentation-models) |
| `speaker-embedding/` | `campplus_en_voxceleb.onnx` | 30 MB | [sherpa-onnx speaker recognition models](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models) (the tag really is spelled that way) |

> If a file is rejected on import, its version differs from the one Trace was tested with. Compare its SHA-256
> with `ModelCatalog.kt`.

**Developers:** `bash scripts/push-speech-models.sh <folder>` pushes speech packs straight into the debug build over
adb, which skips the import screen.

### OCR
Text recognition uses ML Kit with its model bundled in the APK. Nothing to download.

## Project layout

| Module | What it is |
|---|---|
| `:app` | the Android app: Jetpack Compose UI, Room database (`trace.db`, schemas in `app/schemas/`) |
| `:ai` | LiteRT-LM wrapper, all Ask and search logic |
| `:speech` | sherpa-onnx speech recognition, speaker labels |
| `:ai-bench`, `:recognizer-probe` | measuring apps for the phone |
| `tools/`, `scripts/` | PC-side benches and helper scripts |
| `docs/` | maps of each feature (`docs/map/`), decisions log, status |

Search vectors live in a separate, rebuildable `vectors.db`; notification-watcher items in `inbox.db`.

## Development notes

- `./gradlew --offline test assembleDebug assembleRelease` is the full check before a commit.
- Never run `connectedAndroidTest` without
  `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`. Without it, Gradle uninstalls the app and wipes
  its data.
- Personal data folders (`local-audio/`, `local-models/`, `speech-test/`, `test-audio/`) are gitignored and must never
  be committed.
- Design decisions are logged in `docs/DECISIONS.md`, with a one-line index in `docs/DECISIONS-INDEX.md`.
