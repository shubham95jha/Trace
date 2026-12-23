# Trace

Trace is a fully on-device "second brain" Android app for the user's Pixel 9. It has notes, voice notes,
Hindi conversation recording with speaker labels, screenshot OCR, keyword and meaning-based search, "Ask your
notes" with Gemma, conversation summaries, a notification watcher, app lock and encrypted backups. It is for
personal use now, and may go on the Play Store someday.

**Start here:** read `docs/STATUS.md` (what's on main, what's on branches, what needs the phone or the user, what's
next) and `docs/DECISIONS-INDEX.md` (one line per decision). Open `docs/DECISIONS.md` only at the sections you need
(search for `## N.`). Design notes are in `docs/design/`.

## The user
- Knows Java, JavaScript and basic Python, not Kotlin or Android. Claude writes the code. Explain every choice in
  plain terms, compare the options and give an honest opinion. Don't agree just to be polite.
- The user has delegated most decisions. Log each one in `docs/DECISIONS.md` as `## N. Title` with **Chose / Over
  / Why / Revisit if**. Mark it "(decided while you were away; review)" when the user didn't decide it. Use the
  number range your brief gives you. After a merge, run `scripts/decision-index.sh` to regenerate the index. If the
  index has a merge conflict, run the script again.

## Hard rules
- **No INTERNET permission, ever.** Models are copied over USB and imported in the app.
- **Two apps on the phone:**
  - "Trace dev" (`app.trace.android.debug`, debug build) is where all testing happens, but it also holds the user's
    own work: transcript corrections, review answers, ratings and daily notes. **Never clear it (`pm clear`),
    uninstall it or run first-run tests on it.** Install only as an upgrade (`adb install -r`), after pulling the
    review inbox and backing up its database. A build signed with a different debug key can't upgrade it, so never
    "fix" that by uninstalling.
  - "Trace" (`app.trace.android`, release build) is the user's real app with real notes. Never install over it,
    uninstall it or clear it without the user's explicit OK, given each time.
- **Never run `connectedAndroidTest` without** `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`.
  Without that flag it uninstalls the app and wipes its notes and models.
- **Ask before any download.** Say what it is and how big. Skip anything behind a login or licence click.
- Never read or print the keystore password from `%USERPROFILE%\.gradle\gradle.properties`. Never enter PINs or
  passwords on the phone.
- **Never commit:**
  - `local-audio/` (the user's personal family recordings and transcripts; treat them as private);
  - `local-models/`;
  - `speech-test/` and `test-audio/` (read-only test data; don't modify them either);
  - any secrets.
- Don't touch the phone's `/data/local/tmp/trace-test`.
- **Side sessions:** commit on your own branch, don't merge or push, and report the branch and hash. The
  coordinator merges. Only one session changes the Room schema at a time; the brief says which one.
- **At most 4 chats working at once.** Keep heavy output (logcat, build logs, screenshots) in files and give only
  conclusions in chat.

## Build and test
- `./gradlew test assembleDebug assembleRelease` is the standard check. It can take more than 10 minutes, so run
  it in the background and send the output to a file.
- **Modules:**
  - `:app`
  - `:speech` (sherpa-onnx; native lib is gitignored and fetched by `scripts/get-sherpa-onnx.sh`)
  - `:ai` (LiteRT-LM)
  - `:ai-bench` (`app.trace.aibench`, measuring app)
  - `:recognizer-probe` (`app.trace.probe`)
- `tools/summary-bench` is a separate PC-side bench.
- Room database: trace.db, with auto-migrations and schemas in `app/schemas/`. Search vectors live in a separate,
  rebuildable `vectors.db`. Watcher items live in `inbox.db`.
- Release signing key: `%USERPROFILE%\.android\trace-release.jks`, outside the repo.

## Phone gotchas (Windows + Git Bash)
- adb isn't on PATH. Run
  `export PATH="$PATH:/c/Users/Shubham/AppData/Local/Android/Sdk/platform-tools"` first.
- Prefix adb commands that use phone paths with `MSYS_NO_PATHCONV=1`.
- Trace screens use FLAG_SECURE, so screenshots come out black. Use `adb shell uiautomator dump` to read the screen.
- logcat keeps only about 3 minutes. Capture to a file while testing.
- Installing a new build kills a running transcription or recording.
- Before driving the phone, check `topResumedActivity` and don't steal the screen from another session.
- When finished, restore `stay_on_while_plugged_in=0` and `screen_off_timeout=60000`. Don't press power: the phone
  locks and nobody enters the PIN.
- Downloads from GitHub release assets can time out on this PC: the first GitHub IP in DNS (185.199.109.133) is
  unreachable. Workaround: `curl` the file directly and still verify its SHA-256.
