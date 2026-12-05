# Decisions

Each entry: what we chose, what we didn't, why, and what would make us look again.
Newest at the bottom.

## 1. App name: Trace
- **Chose:** Trace ("Save to Trace", "Ask Trace").
- **Over:** Lore (the other finalist; picked by coin toss), Yaad, Smriti, Margin, Hippo, Second.
- **Why:** English, short enough for the text-selection menu, reads naturally both ways.
- **Revisit if:** never needed. The display name can change at any time; only the internal app ID is permanent.

## 2. Fully on the phone
- **Chose:** everything runs on the Pixel 9. No servers.
- **Over:** a home PC or cloud doing the heavy work.
- **Why:** privacy is the point. The phone is strong enough for a 2–4B model.
- **Revisit if:** the small model's answers turn out too weak for daily use.

## 3. Native Android in Kotlin + Jetpack Compose
- **Chose:** Kotlin with Compose.
- **Over:** Java (older XML UI, examples are Kotlin-first), React Native (see below), Flutter.
- **Why not React Native:** the app is mostly native plumbing, not screens: on-device models,
  a recording service, notification access, the text-selection menu, the share sheet, background jobs.
  In React Native, each of those still needs a native module written in Kotlin, plus a bridge to
  JavaScript. React Native's JS engine also doesn't run while the app is closed, which is when the
  recorder, notification watcher and overnight jobs work. iOS support, its main advantage, doesn't
  help: iOS doesn't allow reading other apps' notifications at all.
- **Revisit if:** never for this app.

## 4. No internet permission
- **Chose:** the app declares no INTERNET permission, so Android itself blocks every network call.
- **Over:** internet only for model downloads and link previews.
- **Why:** the app will hold recordings and every incoming notification. A guarantee beats a promise,
  and it also blocks any library's telemetry. Models get copied in over USB or imported from a file.
  Handing off to the Claude/ChatGPT apps uses Android sharing and needs no permission.
- **Revisit if:** a must-have feature needs the network. Adding it later is one line.

## 5. Storage: app-private, not Markdown files
- **Chose:** the app's own private storage, Android auto-backup off, fingerprint lock,
  nightly password-protected backup file to a folder you pick, Markdown export any time.
- **Over:** plain Markdown files in a shared folder (Obsidian-compatible).
- **Why:** shared folders are readable by any app with "all files" access. Too exposed for
  recordings, transcripts and notifications.
- **Revisit if:** you start wanting to edit notes in other apps daily.

## 6. Speech-to-text: two modes, chosen by button
- **Chose:** "Note" (English, to the app) and "Conversation" (Hindi/Hinglish with people).
- **Over:** automatic language detection.
- **Why:** matches how you'll use it; auto-detection on mixed speech is unreliable.
- **Roman script ("kal meeting hai") is fine** for Hindi transcripts. Search leans on an English
  summary of each conversation anyway.

## 7. Hindi model shortlist (being tested in `speech-test/`)
All three run in sherpa-onnx, the same library the Android app will use, so PC results carry over.
- **IndicConformer Hindi** (AI4Bharat, ~200 MB): writes Devanagari; we convert to Roman.
- **Hinglish Swift** (Oriserve, Whisper-base, ~160 MB): writes Roman Hinglish directly.
- **Hinglish Apex** (Oriserve, Whisper large-v3-turbo, ~1 GB): most accurate on paper for
  conversational audio, slowest. Could still work if conversations are processed overnight.
- **Dropped:** Whisper small multilingual (its "translate to English" mode is covered by the
  English summary), and PyTorch/transformers (the Hinglish models were already converted for sherpa-onnx).
- **Speaker labels:** pyannote segmentation 3.0 + CAM++ (VoxCeleb) voice fingerprints.
- **Results on your 5 recordings (2026-12-04, PC):**
  - Pure Hindi: IndicConformer clearly most accurate (got "Ratlam", "seekhni thi", "Vivek sir"); its
    Roman spelling of English loanwords is poor ("boksing", "egjaampal").
  - English: IndicConformer useless (97% word errors). Swift 25%, English-only NeMo 28%, Apex 32%.
  - Apex: repetition loops ("द" ×40) and "nan" junk, 1 GB, 5–7x slower than Swift. Dropped.
- **Proposed:** IndicConformer + Swift (~360 MB). Note mode uses Swift alone; Conversation mode runs
  both and picks per chunk (the language switch needs a better detector than the test's word list).
  English-only NeMo is dropped: no better than Swift on your English, and Swift tolerates Hindi words ("kurtas").
- **Speed on the Pixel 9 (2026-12-04, CPU, 4 threads, phone warm at 41 °C):** IndicConformer ~8x faster
  than real time, Swift ~3x, both together ~2.3x. A 1-hour conversation takes ~25 minutes to transcribe
  with both, plus speaker labelling (not measured). Fine overnight, or right after a short recording;
  too slow to show live text from both models while recording.

## 8. Notification access, not accessibility or a custom keyboard
- **Chose:** read incoming notifications to catch requests (e.g. a WhatsApp ask) for an evening review list.
- **Over:** accessibility service (reads every screen) or our own keyboard (logs all typing).
- **Why:** gets most of the value; the others are heavy, fragile and the most invasive options on Android.
  Known gap: your own sent messages are never seen.

## 9. Minimum Android version: 13 (minSdk 33)
- **Chose:** minSdk 33 (Android 13). targetSdk 37 (Android 17, what the Pixel 9 runs).
  compileSdk 37.1 (Android 17's first quarterly update, which the phone also runs): Compose 1.13
  refuses to build against 37.0. compileSdk only affects the build on the PC, never which phones can install.
- **Over:** 26 (the usual template default, Android 8); 37 (only your phone's version).
- **Why:** the extra phones a lower number reaches can't run an on-device LLM well anyway.
  33 removes two permission code paths for good: screenshot import uses `READ_MEDIA_IMAGES` with
  no old storage-permission fallback, and the recorder's notification permission always exists.
  It also guarantees wallpaper-based colours (Android 12+), so there's no fallback theme to keep.
  37 would buy nothing concrete and would block installing on a spare or family phone.
- **Revisit if:** a library or API we need requires higher, or you want Trace on an Android 12-or-older phone.

## 10. Notes database: Room (SQLite)
- **Chose:** Room 2.8, a layer over SQLite; the file is app-private (`databases/trace.db`).
- **Over:** raw SQLite (`SQLiteOpenHelper`), SQLDelight, DataStore / JSON files, ObjectBox.
- **Why:** Room checks every SQL query at build time and generates the row↔object code. Raw SQLite
  crashes at runtime on a typo and needs hand-written mapping. SQLDelight is the closest rival and is
  good, but Room has the official docs and examples (matters while learning Kotlin) plus built-in live
  queries, migration tooling and full-text search. DataStore and files rewrite everything on each save
  and can't query. ObjectBox has built-in vector search, but for a personal note count, comparing
  embeddings stored in SQLite by brute force takes milliseconds; not worth a second, rarer database.
- **Revisit if:** semantic search gets slow (likely only past ~100k items): try the sqlite-vec
  extension first. Look at Room 3 (alpha as of Dec 2026) once it's stable.

## 11. Never lose notes on an upgrade
- **Chose:** Room writes the schema to `app/schemas/` at every build; it's committed to git, and every
  schema change ships with a migration.
- **Over:** `fallbackToDestructiveMigration()`, the common shortcut.
- **Why:** that shortcut handles a version mismatch by deleting the whole database. The schema history
  lets Room generate and test migrations instead.
- **Revisit if:** never.

## 12. Backup and phone-to-phone transfer both off
- **Chose:** `allowBackup="false"` plus data-extraction rules that exclude every storage area from both
  cloud backup and device-to-device transfer.
- **Over:** `allowBackup="false"` alone.
- **Why:** for apps targeting Android 12+, `allowBackup="false"` only stops Google Drive backup;
  the copy during new-phone setup would still take the data. Consequence: moving to a new phone needs
  Trace's own encrypted backup file (decision 5), so that feature must exist before you change phones.
- **Revisit if:** never for cloud. Device transfer only if the encrypted backup proves too clumsy.

## 13. The no-internet rule is enforced, not just followed
- **Chose:** a `tools:node="remove"` rule for INTERNET in the manifest, and checking the built APK's
  permission list.
- **Over:** simply not asking for INTERNET.
- **Why:** every library's manifest is merged into the app's, so a future dependency could add INTERNET
  without us noticing. The remove rule strips it whoever adds it.
- **Revisit if:** decision 4 changes.

## 14. Build setup: command line, pinned toolchain
- **Chose:** Gradle wrapper pinned to 9.9.3 with its SHA-256 checksum; Android Gradle Plugin 9.5.3;
  Kotlin 2.5.0; all versions in one catalog (`gradle/libs.versions.toml`); SDK packages installed only
  by hand with `sdkmanager` (`android.builder.sdkDownload=false`).
- **Over:** Android Studio (not installed; the project opens in it unchanged if you install it later);
  AGP's bundled Kotlin 2.2.10; versions scattered across build files.
- **Why:** every build, on any PC, uses the same tools, and a tampered Gradle download is refused.
  Kotlin 2.5.0 matches the 2026 Compose and Room libraries; 2.2.10 is over a year old.
  Nothing downloads without us deciding to.
- **Revisit if:** a library needs newer AGP/Kotlin. Bump the catalog every few months.

## 15. Objects wired by hand, no dependency-injection library
- **Chose:** `TraceApplication` creates the database once; a small factory hands the DAO to the ViewModel.
- **Over:** Hilt (Google's DI library) or Koin.
- **Why:** with one database and one screen, a DI library adds annotation processing, generated code
  and new concepts for no gain. The hand-written version is about ten readable lines.
- **Revisit if:** the recorder service, background jobs and several screens all need the same objects
  (models, database, settings). That's when Hilt starts paying for itself.

## 16. App ID: `app.trace.android`
- **Chose:** `app.trace.android` as the permanent applicationId (also the Kotlin package name).
- **Over:** `com.example.*` (Play rejects it), your work email's domain (blurs whose project this is),
  your own name (a permanent public string if it's ever on Play), a generic name-free ID like
  `app.secondbrain` (more likely already taken on Play).
- **Why:** neutral and unlikely to collide. If the app is renamed, the ID simply stays, the way
  X still uses `com.twitter.android`; nobody sees it.
- **Revisit if:** never. Changing it makes a new app; notes would move only via export/import.

## 17. Two apps on the phone: "Trace" for real notes, "Trace dev" for development
- **Chose:** debug builds get the app ID `app.trace.android.debug` ("Trace dev", orange icon) and their
  own database; release builds are the "Trace" you use daily.
- **Over:** one app ID for both, with development builds installed over the real app.
- **Why:** development builds will have bugs, and a broken migration can wipe a database. With a separate
  app, experiments (including several sessions installing builds in parallel) only ever touch test data.
  Your real notes change only when a release build is installed on purpose.
- **Revisit if:** never.

## 18. Release signing: Trace's own key, kept outside the repo
- **Chose:** an RSA 4096 key at `%USERPROFILE%\.android\trace-release.jks` (alias `trace`, owner just
  "CN=Trace", valid ~27 years), made once by `scripts/create-release-key.ps1` with a password you choose.
  Its location and password live in `%USERPROFILE%\.gradle\gradle.properties`. Release builds are shrunk
  by R8: 2.2 MB instead of 33.7 MB.
- **Over:** the automatic debug key (if this PC's copy is lost, updating means uninstalling, which deletes
  every note); key or password in the repo (anyone with the repo could sign "updates"); typing the
  password at every release build (safer at rest, but tedious enough to invite workarounds).
- **Why:** Android installs an update only if it's signed with the same key as the installed app, so the
  key matters as much as the notes. The password sits next to the key file in your user folder; anyone
  who can read one can read the other, so storing it there adds little risk. No personal name goes into
  the certificate, which anyone with the APK can read.
- **Must do:** back up the .jks file and the password together, somewhere other than this PC.
  The key's certificate SHA-256 is `3c7a788cb3e91cff5039b09aecbf060ee7487b5328c2394aabad910621103765`
  (public, safe to share); use it to check that a backup copy is the right key.
- **Revisit if:** the app goes on Play (then this key becomes the upload key for Play App Signing).

## 19. Deleting a note: instant, with Undo
- **Chose:** delete happens at once and the list shows "Note deleted · Undo" for 10 seconds. Undo puts
  the identical note back (same id, same dates). Delete lives in the note's own screen (bin icon), and
  emptying a note's text deletes it the same way.
- **Over:** an "Are you sure?" dialog; swipe-to-delete in the list; a Trash folder (soft delete).
- **Why:** people learn to tap through confirmation dialogs without reading them, so a dialog adds a tap
  to every delete and still doesn't catch the mistake. Undo fixes the mistake itself. Swipe is the easiest
  gesture to trigger by accident while scrolling. A Trash needs a "deleted" column on every query, a
  screen to browse it and a clean-up job: too much for text notes today.
- **Revisit if:** notes get files (voice audio, screenshots). Undo would then have to restore files too,
  so switch to a Trash that removes them for good after ~30 days. Also if you ever wish you could get
  back a note deleted more than 10 seconds ago.

## 20. Editing: the note's own screen, saved when you leave it
- **Chose:** tap a note to open it full screen; it's directly editable; ← or the back gesture saves.
  The keyboard opens only when you tap the text, since opening a note is often just to read it. The two
  screens (list, editor) are switched by one remembered variable, no navigation library.
- **Over:** a dialog with a text box (cramped for long notes); editing inside the list (fiddly with the
  keyboard); an explicit Save button with "discard changes?" (a tap more, and easy to lose an edit);
  Jetpack Navigation (a library and concepts for two screens).
- **Why:** this is how Google Keep and most phone note apps behave, so nothing has to be learned, and
  leaving the screen never loses typing.
- **Revisit if:** we reach three or more screens (search, settings, recordings): then Navigation Compose
  starts to pay for itself.

## 21. `editedAt` column: database version 2, Room auto-migration
- **Chose:** a nullable `editedAt` timestamp (null = never edited), shown as "· edited" on cards and in
  exports. Room generates the upgrade SQL from `app/schemas/1.json` → `2.json`
  (`ALTER TABLE notes ADD COLUMN editedAt INTEGER DEFAULT NULL`). Edits use a targeted
  `UPDATE notes SET text, editedAt WHERE id`, not Room's `@Update`.
- **Over:** no edit time at all; a hand-written migration; `@Update` (writes back every column).
- **Why:** knowing a note changed is useful now (the card, the export) and later (search must re-index
  edited notes). Room's generated migration can't have a typo, and Room checks the upgraded table
  matches the new schema exactly. `@Update` with an old copy of a note in an open editor would quietly
  undo anything else that changed meanwhile, such as a future search-index column.
- **Tested:** installed the version-1 app on the phone, saved three notes, installed version 2 over it:
  notes intact, database `user_version` 2, `editedAt` empty for the old notes.
- **Revisit if:** a migration needs more than adding columns (renames, splitting a table): write it by
  hand and add Room's migration tests (`room-testing`, a test-only library) first.

## 22. "Save to Trace": save first, then offer Undo and Edit
- **Chose:** one small see-through screen handles both the text-selection menu (`PROCESS_TEXT`) and the
  share sheet (`SEND`, plain text). The text is saved the moment you pick "Save to Trace"; a card at the
  bottom of the app you're in says "Saved to Trace" with **Undo** and **Edit**, and closes by itself after
  5 seconds (longer if Android's accessibility "time to take action" asks for it) or when you tap anywhere
  else. Edit turns the card into a text box; Done, back or a tap outside saves the edit. Shared page
  titles are kept above the link. In development builds the entry reads "Save to Trace dev".
- **Over:** a silent toast "Saved" (no way to undo a mis-tap or add a thought); opening an editor first and
  saving on a Save button (a second tap for every capture, and the one you skip is the one you lose);
  opening the full Trace app (pulls you out of what you were reading).
- **Why:** capture should cost one tap, and a mistake should cost one more. Undo covers mis-taps; Edit
  covers "save this, and here's why". You never leave the app you were in.
- **Known trade-off:** any app in the foreground can hand Trace text this way, like any share target. It is
  never silent (the card appears, with Undo), but it means future features must treat note text as
  untrusted input (e.g. when the local model reads notes).
- **Not handled yet:** text shared as a file (`.txt` attachments) rather than as text.
- **Revisit if:** you find yourself undoing often (then ask before saving), or wanting to pick a type/tag
  while saving.

## 23. Writes run in an app-wide scope, through a `NoteRepository`
- **Chose:** `NoteRepository` holds the note rules (trim, empty = delete, edit timestamp) and runs every
  write in a coroutine scope owned by `TraceApplication`. Screens call the repository, not the DAO.
- **Over:** writing from each screen's own scope (`viewModelScope`); wrapping writes in `NonCancellable`.
- **Why:** the "Save to Trace" popup closes right after Undo or Done; its own scope is cancelled with it
  and could cut a write short. The app scope lives as long as the process. Google's guidance is exactly
  this ("work that should outlive the screen goes in an application scope"); `NonCancellable` is meant
  for clean-up code. With two screens writing notes, the rules also belong in one place.
- **Revisit if:** together with #15 (dependency injection), when more parts of the app need shared objects.

## 24. Markdown export: one file, picked with Android's "Save to…" screen
- **Chose:** ⋮ → "Export as Markdown" opens Android's own file picker (Storage Access Framework); you choose
  the folder and name (suggested "Trace notes YYYY-MM-DD.md"). One UTF-8 file, oldest note first, each
  note under a `## 2026-12-04 10:15` heading (plus "· edited …" when edited), separated by `---`.
  Note text is copied as is, except two spaces are added at the end of a line that continues on the next
  line, so line breaks survive Markdown.
- **Over:** a storage permission and a fixed folder (permission not needed with the picker, and Trace
  can't see any other file); one file per note in a folder (Obsidian style; more files, a folder picker,
  and name clashes to handle); newest first (reads backwards as a document); local date style like
  "4 Dec 2026" (ambiguous across countries, doesn't sort).
- **Why:** this is the "Markdown export any time" from #5: a readable copy you own that opens anywhere.
  It is not the backup: it carries no ids and isn't meant to be imported back as-is.
- **Revisit if:** you start using Obsidian or similar (then one file per note), or once the encrypted
  backup exists and an import from Markdown is wanted.

## 25. Icons: four copied vector files, no icon library
- **Chose:** the back, bin, ⋮ and tick icons as small XML vector files in `res/drawable`, with path data
  from Google's Material Icons (Apache 2.0 licence).
- **Over:** `material-icons-core` (Material 3 1.5 no longer brings it along, so it would be a new
  dependency); `material-icons-extended` (thousands of icons, a large library for four).
- **Why:** no new library, no download, and each icon is a dozen lines you can read.
- **Revisit if:** the app needs dozens of icons.

## 26. Speech engine: sherpa-onnx 2.0.3 in its own `:speech` module, native library checksum-pinned
- **Chose:** a Gradle library module `:speech` holding (a) sherpa-onnx's native library for 64-bit ARM only
  (`libsherpa-onnx-jni.so`, 25 MB, onnxruntime linked in) taken from the official
  `sherpa-onnx-v2.0.3-android-static-link-onnxruntime.tar.bz2` release archive, kept out of git and installed by
  `scripts/get-sherpa-onnx.sh`; (b) the 7 Kotlin API files it needs, copied unchanged from tag v2.0.3 (commit
  `38016c6`, Apache-2.0); (c) Trace's own small API on top (`Transcriber`). SHA-256 of the archive and the library
  are in `speech/sherpa-onnx.sha256`; the script checks both and every build re-checks the library.
- **Over:** the official AAR (40 MB, compiled code you can't read, 4 CPU types; and Android's build tools refuse a
  local `.aar` inside a library module's own build, so it needs a workaround); the shared-onnxruntime archive
  (two `.so` files instead of one); committing the `.so` to git (25 MB more in the history with every upgrade);
  third-party repackagings on JitPack/Maven (one more party to trust); building from source (needs the NDK, CMake
  and an hour of setup).
- **Why:** same version as the PC test, so its results carry over. Every phone that can run Trace's on-device LLM is
  64-bit, so one CPU type is enough. The library needs only Android's own system libraries and is 16 KB-page
  aligned (required on newer Android phones). Reading the Kotlin files shows exactly what the native code receives. A separate
  module means the app reaches speech only through `Transcriber`, and release builds stay 25 MB smaller until
  voice notes ship (only debug builds depend on `:speech` for now).
- **Revisit if:** sherpa-onnx is published on Maven Central (then a normal dependency with Gradle's checksum
  verification); at an upgrade (copy the 7 files, update the checksum file); if we ever need an emulator build.

## 27. Trying speech on the phone: a debug-only "Speech lab" screen
- **Chose:** `SpeechLabActivity` in `app/src/debug/`, so only "Trace dev" has it, with its own launcher icon. It lists
  WAV clips in the dev app's storage, transcribes them and shows the timings. It can also be started from the PC
  (`am start ... --ez autorun true --ei threads 4 --ei passes 3 --es clip <name>`), and it logs every result under the
  tag `SpeechLab`. While it works it keeps the screen on, and in autorun mode it shows over the lock screen.
  It never unlocks the phone. PC-side JUnit tests cover the pure-Kotlin part (the WAV reader).
- **Over:** instrumented tests (`connectedAndroidTest`). A library module's tests run in a separate test app with its
  own storage, which Gradle uninstalls after each run, so the 160 MB model would have to be pushed every time, and
  they install a package other than Trace dev. A button on the notes screen: another session is rebuilding that
  screen, and release builds would carry it.
- **Why:** it runs in the real app process, reads models from the exact folder voice notes will use, and gets the
  same CPU scheduling as the real app. That last point turned out to matter a lot (#29).
- **Revisit if:** we want automated regression checks: an instrumented test in `:app` reading the already-pushed model.

## 28. Models are imported into app storage, not bundled in the APK
- **Chose:** model files live in app-private storage, `files/models/<model>/`. The `:speech` module only takes file
  paths and doesn't care how they got there. For development: `scripts/push-speech-models.sh` (adb push to
  `/data/local/tmp/trace-speech-dev`, then `run-as` copies into Trace dev's storage; SHA-256 checked at each hop,
  staging folder deleted). For you as a user (designed, not built yet), see below.
- **Over:** bundling the models in the APK (~160 MB now, ~360 MB with IndicConformer).
- **Why:** the LLM (Gemma 4 E2B, well over 1 GB) can't go in an APK anyway, so an import path has to exist; one
  mechanism then serves every model. Bundling would put 160–360 MB into every update and every USB install while
  developing, and keep the model inside the APK in addition to any extracted copy. Models could also no longer be
  swapped without a rebuild. The cost: a one-time setup step, and the app must handle "model missing" gracefully.
- **User-facing import (design):** Settings → Speech models shows each model as missing/ready with its size.
  You copy the model folder (same layout as `speech-test/models`, e.g. `hinglish-swift/`) to the phone over USB,
  e.g. into Download. "Import" opens Android's folder picker (`ACTION_OPEN_DOCUMENT_TREE`). No storage permission is
  needed: the picker grants access to that folder only. The app copies each file into a hidden temporary folder,
  computing SHA-256 while copying, and compares it with the hashes built into the app for that model version.
  Then it renames the folder into place in one step, so a half-copied or tampered model is never used.
  A wrong file is refused by name. Afterwards you can delete the copy in Download.
  Chose a folder over a single `.zip` (one file to move, but 160 MB to unpack on the phone and a packing step on the PC).
- **Revisit if:** Trace goes on Play: Play Asset Delivery can deliver model packs through the Play Store itself, still
  with no INTERNET permission in Trace.

## 29. Speech runs with 4 threads, and only while Trace is on screen or in a foreground service
- **Measured (2026-12-04, Pixel 9, inside the app via the Speech lab, Hinglish Swift, 4 threads, screen on):**

  | Clip | Audio | Transcription time | Faster than real time |
  |---|---|---|---|
  | English.wav (your recording, same file the CLI timed in #7) | 49.4 s | 11.4-11.6 s | 4.3x |
  | combined-5-voices.wav (public, 5 speakers) | 43.4 s | 10.3-11.4 s | 3.8-4.2x |
  | common_voice_hi_23796065.wav (public, one sentence) | 4.7 s | 0.8-0.9 s | ~5.5x |

  Loading the model takes ~2 s (5.7 s the very first time after copying it in). While loaded it uses ~540 MB of
  memory, about 3x the file size, so `close()` it when not needed. The phone started cool (SoC 43 °C, no CPU caps)
  and reached its 47 °C throttle point after ~35 s of work. The best run seen, on a cool phone, was 7.4 s for
  English.wav (6.7x).
- **Versus the CLI in #7** (~3x, 4 threads, phone at 41 °C): the app is at least as fast, so going through Kotlin and
  JNI costs nothing measurable. Text is the same model output: on the identical public clip, 7 of 9 pieces match the
  PC word for word and the other two differ by one word, where the model is unsure either way.
- **Chose:** 4 threads, and speech work only while Trace is visible or inside a foreground service.
- **Over:** plain background work. With the screen off, or the app not in front, Android confines the app to the four
  slow cores (cpuset "background": cores 0-3, 1.95 GHz max). The same English.wav then took 21-48 s (1.0-2.3x).
  A foreground service gets cores 0-6 (everything except the fastest X4 core). Also over 6 threads (3.5x) and
  8 threads (1.6-2.4x): the extra threads land on slow cores and every step waits for the slowest one.
- **Why:** measured. Speed swings about 2x with temperature, so any future number needs the thermal state next to it.
- **Consequence for voice notes:** transcribing only after you stop recording means a 1-minute note waits ~14 s.
  Better: transcribe each piece as soon as the voice detector hears a pause, while you're still talking. Then only
  the last piece is left when you stop (~1-2 s), however long the note.
- **Revisit if:** heat or battery becomes a problem. 2 threads ran within ~10% of 4 (12.0-12.5 s), so it may be the
  better trade, but measure energy first. Also try Android's performance hints (ADPF), which can ask the system to
  keep the fast cores up for a job.

## 60. Embedding model: EmbeddingGemma 2, text-only variant (proposed; decided while you were away; review)
- **Proposed:** EmbeddingGemma 2's text-only `.litertlm` (270M parameters, listed at 165 MB, Apache 2.0, 768-number
  vectors that can be cut to 512/256/128, up to 8,192 tokens in). Details: `docs/design/semantic-search.md` §1.
- **Over:** EmbeddingGemma v1 300M (2k input, Gemma's custom licence, needs our own tokenizer code); Granite 97M
  multilingual R2 (names Hindi, tiny, but needs ONNX Runtime as a second engine); Qwen3-Embedding-0.6B (3–4x bigger).
- **Why:** runs in the same library and file format as the Ask model, so one engine in the app.
- **Unknown:** Hindi and especially Roman Hinglish quality isn't published for any option. A 30-query test on sample
  notes decides it before app work; Granite is the fallback.
- **Revisit if:** that test shows poor Hinglish hits, or ML Kit ships EmbeddingGemma 2 as a system service.

## 61. One AI runtime: LiteRT-LM in a new `:ai` module (proposed; decided while you were away; review)
- **Proposed:** `com.google.ai.edge.litertlm:litertlm-android`, pinned to an exact version (0.20.1 is the latest,
  released 3 Dec 2026), for both embeddings (`EmbeddingEngine`) and the Ask model (`Engine`/`Conversation`), inside a
  `:ai` Gradle module the app reaches only through a small Trace API, like `:speech` (#26).
- **Over:** MediaPipe LLM Inference (maintenance-only on Android); llama.cpp (no GPU path for Tensor, our own JNI);
  ONNX Runtime (only needed for non-Google models); `latest.release` as the version (builds would change by themselves).
- **Why:** one library, one file format, Kotlin API with streaming `Flow`, loads from a file path in app storage.
- **Check when adding:** merged manifest (INTERNET must stay stripped, #13), APK size, 16 KB alignment.
- **Revisit if:** the GPU backend fails on the Pixel 9 and CPU is too slow.

## 62. Vectors: BLOB column in Room, brute-force search in memory (proposed; decided while you were away; review)
- **Proposed:** a `chunks` table (note id, position, 768 normalised float32 as a BLOB, model id, note version);
  search = dot product against all vectors held in one `FloatArray`. Schema in `semantic-search.md` §7, to be added
  by whoever owns the schema.
- **Over:** sqlite-vec (v0.1.9, still pre-1.0, and needs Room's bundled SQLite driver to load extensions); a separate
  vector file (backup/undo would have two stores to keep in step); ObjectBox (#10).
- **Why:** 10,000 chunks = 30 MB and under 10 ms per search (arithmetic, to be measured). Same DB = backup, delete
  and undo keep working with no special cases.
- **Revisit if:** past ~50,000 chunks: cut to 256 numbers first, an index after that.

## 63. Chunking and when to embed (proposed; decided while you were away; review)
- **Proposed:** short note = one chunk; long notes split at paragraphs/sentences (incl. `।`) into ~200-token chunks
  with one sentence of overlap. Embed right after save/edit in the app scope (#23); a catch-up pass on app start
  re-embeds missing, edited or other-model chunks; big re-indexes only while Trace is on screen or in a foreground
  service (#29). No model imported = keyword search only.
- **Over:** one vector per whole note (blurs long transcripts); WorkManager from day one (a new library, not needed yet).
- **Revisit if:** the quality test favours bigger chunks, or indexing on save feels slow.

## 64. Hybrid search with Reciprocal Rank Fusion (proposed; decided while you were away; review)
- **Proposed:** run keyword and vector search, merge by `1/(60+rank)` summed over both lists, drop vector hits
  under a similarity floor (~0.3, to tune).
- **Over:** vector-only (misses exact names/numbers, weak on Hinglish likely); keyword-only (misses meaning and the
  other language); weighted score sums (keyword and cosine scores aren't on the same scale).
- **Revisit if:** the quality test shows one side drowning the other.

## 65. Ask model: Gemma 4 E2B (proposed; decided while you were away; review)
- **Proposed:** `gemma-4-E2B-it.litertlm` (2.58 GB, Apache 2.0). Google's numbers on a Samsung S26 Ultra: 52 tokens/s
  out, 0.3 s to first token on GPU, 676 MB peak; CPU 47 tok/s, 1.7 GB. Pixel 9 estimate 15–30 tok/s, to measure.
  Details: `docs/design/ask.md` §1.
- **Over:** Gemma 4 E4B (better on paper, ~2.5x slower, 3.65 GB; try side by side later, same code); Qwen3.5-2B
  (runner-up if Gemma's Hindi is poor); Sarvam-1 (non-commercial, not a chat model); Gemini Nano via AICore (no
  import, but Google picks the model and its updates; Pixel 9 support unconfirmed; plan B).
- **Unknown:** Hindi/Hinglish answer quality (Hindi isn't among Google's named "35+" languages); whether the GPU
  backend works on Tensor G4.
- **Revisit if:** quality questions fail often, or answers are too slow on the Pixel.

## 66. Ask answers only from retrieved notes, with checked citations (proposed; decided while you were away; review)
- **Proposed:** hybrid search → best 6–8 chunks (≤ ~2,000 tokens) → numbered `<notes>` block + fixed instructions →
  streamed answer with `[n]` citations the app turns into links. If nothing relevant is found the model isn't run.
  Citations to unknown numbers are removed; uncited answers are flagged; the source notes are always listed.
  Fresh conversation per question, temperature ~0.2, 4k context, model has no tools. Prompt in `ask.md` §3.
- **Over:** letting the model answer from its own knowledge; long chat history (bigger prompts, old answers leak in);
  a large context stuffed with 20+ notes (slower first word, more confusion).
- **Why:** a small model is good at reading and poor at remembering; every guard here is cheap. Notes are untrusted
  input (#22), so they're fenced off as data and the model can't act on anything.

## 67. Importing big models: one file, picker, hash while copying (proposed; decided while you were away; review)
- **Proposed:** extends #28 to single large files: Settings → AI models → Import → `ACTION_OPEN_DOCUMENT` → free-space
  check → copy into `files/models/<model>/.importing` in a foreground service, SHA-256 while copying → rename into
  place. Known hashes are built in; an unknown hash can be accepted only after a warning.
- **Over:** reading the model straight from Download (LiteRT-LM needs a file path, and other apps can change that copy);
  refusing every unknown hash (each new model version would need an app update).

## 68. Ask runs only on screen, one heavy model at a time (proposed; decided while you were away; review)
- **Proposed:** load the LLM when the Ask screen opens, close it ~60 s after the last answer or when Trace leaves the
  screen; the `:ai` module never keeps speech, the LLM and a re-index loaded together.
- **Why:** background work only gets slow cores (#29); 12 GB is plenty for one model, wasteful for three.
- **Measure:** battery and temperature over 20 back-to-back questions, GPU vs CPU energy.
