# Map: app wiring, new screens, app lock, privacy, error log, models, build

## How the app is wired
- `TraceApplication.kt` creates every app-wide object once, `by lazy`: `database`, `notes`, `tasks`, `reminders`,
  `conversations`, `screenshots`, `ai`, `appLock`, `feedback`… No dependency-injection library (15). Get one with
  `(context.applicationContext as TraceApplication).notes`.
- `appScope` outlives screens. Writes belong there; `NoteRepository` and `Tasks` do that themselves, `Conversations` mostly.
- `onCreate` order matters: error log first, then the lock, then recovery (conversations before voice notes), then the rest.
- `MainActivity` holds Home. Every other screen is its own activity with an `openX(context)` function.
- Modules: `:app` → `:speech`, `:ai`. The last two have no UI and don't know Room entities of the app.
- Background work: WorkManager for jobs, `ConversationService` for conversations, `appScope` for voice notes. No exact
  alarms.

## Adding a screen
1. An activity in its feature's package, with `setLockedContent { … }` (from `lock/LockGate.kt`), never plain `setContent`.
   It brings the app lock, `TraceTheme`, blocked screenshots and "keyboard, don't learn".
2. In the manifest: `android:exported="false"`, written out.
3. Bars and rows from `ui/theme/Expressive.kt` (`TraceTopBar`, `BackButton`, `GroupedRow`).
4. An entry point: usually one line in Home's ⋮ menu (`docs/map/home-and-notes.md`).
5. `ManifestSecurityTest` fails **on purpose** for a new exported component or a screen without the lock. If that is really
   wanted, change its list in the same commit and log a decision.

## Privacy rules (the user's first priority)
- No INTERNET. The manifest removes it with `tools:node="remove"`, in case a library asks for it. Same for Play delivery.
- Nothing private in logcat, notifications, file names, the error log or commits. Notifications: a title
  at most (the morning one lists up to 5 lines while the app lock is off, 706).
- Notifications and widgets open through the lock. Widgets show titles only while the lock is off.
- Only two release screens skip the lock: `CaptureActivity` and `LockScreenNoteActivity`. They add notes and can't read any.
- Text from outside (notifications, shared text, OCR) reaches Gemma only as marked data, never as instructions.
- The review inbox and the PC's read-only file door (`PcFilesProvider`, fixed list in `PcFiles`, 827) are in `app/src/debug/`:
  reachable only through `adb shell` and not in the real Trace.
- ML Kit may hand usage statistics to Google Play services, which has internet. Whether it does was never checked on the phone; then
  the user chooses (205).

## Error log (`errors/`)
In every `catch` that hides a failure, next to the `Log` call: `ErrorLog.caught(ErrorLog.Feature.X, t)`. For a save or a start-up
step use `attempt(feature, onFailed)`, which does both (822). Add a `Feature` for a new area. Messages pass `Redact`, which drops every word it doesn't know, so don't put details in them. The log is in
`no_backup/error-log/`, shown under ⋮ → Error log, and copied to the PC by `scripts/review-sync.py pull`.

## Models
Exact files and checksums: `speech/…/ModelCatalog.kt`, `ai/…/AiModels.kt`. `models/ModelInstaller` copies a file the user
picks, checks size and SHA-256, and swaps it in with a rename. A new model means: the user's OK for the download, a catalogue
entry (speech: also `SpeechModels` and the mode lists), the text in `ModelsActivity`, copying over USB, importing.

## Build facts
- minSdk 33, target 37, arm64 only. Libraries are pinned; Gradle works `--offline`.
- Release builds run R8. Native libraries that call back into Kotlin need keep rules: `ai/` and `speech/consumer-rules.pro`.
  Try a release build after touching either.
- Trace dev = `daily` build: made like the release, `.debug` suffix, not debuggable (829); `debug` still installs over it.
  Trace = `release`, signed with the user's key. `trial` = Trace test, made-up notes
  from `app/src/trial/` (826). R8 renames classes: load resources by full path. It also
  removes what is only started by name: rules in `app/proguard-rules.pro`, check with `scripts/check-shrunk.py` (808).
- `scripts/trace-test.py` drives Trace test: `install`, `fill`, `measure`, `models` (slow build only) and the phone checks
  (`docs/design/holiday-phone-checks.md`). Changed a text on a screen? `scripts/test_trace_test.py` says if they look for it (880-885).
- `libsherpa-onnx-jni.so` isn't in git (`scripts/get-sherpa-onnx.sh` downloads it: ask first, or copy it, see `CLAUDE.md`).

## Tests
`ManifestSecurityTest`, `LauncherStartTest`, `lock/LockPolicyTest`, `errors/*Test`, `models/ModelInstallerTest`,
`ui/NoKeyboardLearningTest`.

## Decisions
Basics 1–18 · sherpa-onnx, models 26–29, 34–35 · back-gesture crash 80 · app lock 67–72 · privacy review 200–205, 260–262 · review
inbox 175–179 · Trace test, PC door, installing, fast build 826–829 · icon tap 232 · AI runtime and models 95–96, 100 · error log 450–459. Findings:
`docs/design/security-review-2026-12.md`.
