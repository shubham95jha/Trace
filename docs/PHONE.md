# Working on the phone

Only for sessions whose brief says they may use the phone. It is the user's own Pixel 9, in daily use. Commands are for Git
Bash.

## Before anything
```
export PATH="$PATH:/c/Users/Shubham/AppData/Local/Android/Sdk/platform-tools"   # adb isn't on PATH
export MSYS_NO_PATHCONV=1   # or Git Bash rewrites phone paths. PC paths must then be C:/… or relative
adb devices
adb shell "dumpsys telephony.registry | grep mCallState; dumpsys power | grep -m1 mWakefulness; \
  dumpsys activity activities | grep -m1 topResumedActivity; dumpsys activity services app.trace.android.debug | grep ServiceRecord"
```
- **Every `mCallState` line must be 0 (one line per SIM), before every tap or key press**, not just once. A tap once
  answered the user's call.
- `topResumedActivity`: don't take the screen from the user or from another session.
- A Trace service in the list means a recording or transcription is running. **Don't install then: it kills it.**
- Never enter a PIN or password, never press power (the phone locks and nobody is there to unlock it), and don't touch
  `/data/local/tmp/trace-test`.

## Installing on Trace dev
Trace dev (`app.trace.android.debug`) holds the user's own work. `python scripts/install-dev.py <apk>` does all of this (828).
Trace test may be in use by another chat: ask before installing over it. By hand: upgrade only, in this order, and stop if a step fails:
1. Checks above: no call, no recording or transcription, Trace dev not in front (or the screen is off).
2. Pull the review inbox: `python scripts/review-sync.py pull local-audio/review-inbox/<date>-before-install.json`
3. `python scripts/install-dev.py <apk> --check` copies the databases to `local-audio/trace-dev-db-backup-<time>/`, checks and
   counts them, and installs nothing. (`run-as` no longer works: Trace dev isn't debuggable since 829. Read single files with
   `scripts/devfiles.py`.)
4. `adb install -r app/build/outputs/apk/daily/app-daily.apk` (from `:app:assembleDaily`). Anything but "Success": stop. Never uninstall to fix it, never
   add `-d`. A refused older build means its branch lacks the newest database: merge main into it (820).
5. Copy the database again: same number of notes, the expected version. Check that the real Trace's `lastUpdateTime`
   (`adb shell dumpsys package app.trace.android`) hasn't changed.
6. Write the install into `docs/STATUS.md` (lead chat).

`local-audio/` is in the main checkout, not in a worktree. Only build and install from a branch the lead chat agreed to.

## Looking and tapping
- Trace blocks screenshots, so they come out black. Read the screen with
  `adb shell uiautomator dump /sdcard/ui.xml && adb shell cat /sdcard/ui.xml > <scratchpad>/ui.xml`, then delete it on the phone.
- logcat keeps only about 3 minutes. Start it before the test and write to a file: `adb logcat -v time > <file>`.
  Useful tags: `TraceAi`, `TraceChat`, `TraceRelated`.
- Private text can show up in dumps and logs. Keep them in the scratchpad or `local-audio/`, and quote no note text in chat.
- For a long test: `adb shell settings put global stay_on_while_plugged_in 3`. **At the end put back**
  `stay_on_while_plugged_in 0` (global) and `screen_off_timeout 60000` (system).
- **In Trace test, `scripts/trace-test.py` does the tapping** (order: `docs/design/holiday-phone-checks.md`). It checks call, lock,
  shade and app together with each tap, and puts battery, stay-on, time-out, pop-ups and rotation back. Cut off? Run its `restore`.
- Before posting test messages: no app allowed in the watcher, only then notification access (882). `requests` does it.
- On-phone tests: never `connectedAndroidTest` without `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`.
- After a test, read the error log: `python scripts/review-sync.py errors`.

## Models and downloads
- The app has no internet. Copy a model over USB to a folder in the phone's Download, then import it: ⋮ → Settings → Models → Choose
  folder. `scripts/push-speech-models.sh` needs a debug build of Trace dev.
- Downloads on this PC (with the user's OK): GitHub release files can time out, because the first address GitHub gives
  (185.199.109.133) can't be reached. Fetch the file with `curl` directly, and still check its SHA-256.

## Upgrading the real Trace
**Only with the user's explicit OK, given at that moment.** Trace dev isn't involved. Never uninstall or clear either app.
1. In the real Trace: ⋮ → Back up now, and ⋮ → Export as Markdown (from Decision 900 on both are under ⋮ → Settings). Copy both files to the PC. Note how many notes the backup
   message shows. (No "Back up now" in the menu? Then the Markdown file is the only copy, and step 5 is skipped.)
2. Check that the APK's certificate SHA-256 is `3c7a788c…103765` (Decision 18), with `apksigner.bat verify --print-certs` from
   `C:/Users/Shubham/AppData/Local/Android/Sdk/build-tools/`. Then `adb install -r app-release.apk`: no uninstall, no `-d`.
3. Open Trace. No crash, the same number of notes. Look at an edited note, a Hindi note and an old voice note: ▶ plays it.
4. "Back up now" asks for no new password. Automatic backups still shows its folder, and a file appears the next night.
5. Restore the backup from step 1: the preview must say that every note is already there (0 to add).
6. Speech models are still "Ready". Record a short voice note: it gets its text. With the AI models imported: one search and
   one Ask answer.

What was proven on the PC beforehand: Decision 192.
