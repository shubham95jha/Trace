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

## 50. Keyword search: one `LIKE` per word, no index, no schema change (decided while you were away; review)
- **Chose:** the search box's text is split into words at spaces; a note is shown only if it contains every word,
  in any order, anywhere (also inside a longer word: "kitab" finds "kitaben", "किताब" finds "किताबें"). Each word
  becomes `text LIKE '%word%' ESCAPE '\'`, joined with `AND`, newest note first. `%`, `_` and `\` you type are
  escaped, so "50%" looks for a literal "50%". The words go to SQLite as parameters, never pasted into the SQL.
  The query is Unicode-normalised (NFC) first, so a Hindi letter typed as one code point or as two finds the same
  thing. Duplicate words are dropped; more than 32 words are cut to 32 (can only show more notes, never fewer).
  The SQL is built at run time (`@RawQuery`), because a fixed `@Query` can't have a varying number of conditions.
- **Over:** a fixed query with N slots padded with `%` (a hard word limit, and empty slots still cost a scan);
  `json_each` over a list of patterns (Room's build-time checker has JSON support, but not every phone's SQLite is
  guaranteed to, and the phone wasn't here to check); filtering in Kotlin after loading every note (loads every
  note into memory at every keystroke); an FTS full-text table (#52).
- **Why:** no schema change (only the voice-notes session may change the schema right now), works for Devanagari
  and Latin alike, and substring matching suits Hinglish, where the same word gets spelled and suffixed many ways.
  Cost: every search reads every note (a "full scan"). SQLite scans a few thousand short notes in milliseconds.
- **Known limits:** case-insensitive for A-Z only. SQLite's built-in `LIKE` doesn't fold other letters (É/é);
  Devanagari has no case, so it's unaffected. Hindi typed in Latin letters doesn't find Devanagari text and the
  other way round ("doodh" ≠ "दूध"): that's for semantic search (session D's design). Notes whose stored text uses
  a different Unicode spelling than NFC may be missed (rare: text pasted from some websites).
  Losing build-time SQL checking: `KeywordSearchTest` checks the SQL text, `NoteSearchTest` runs it on the phone.
- **Revisit if:** searches feel slow (then #52), or transliteration matching is wanted.

## 51. Search screen: magnifier in the title bar, live results, matches highlighted (decided while you were away; review)
- **Chose:** a magnifier button next to ⋮ swaps the title for a search box with the keyboard up. The list filters
  as you type, starting once you pause for 250 ms; clearing the box (✕) shows every note at once. ← or back closes
  the search. While searching, the "Write a note" box is hidden. Matching words get a coloured background in the
  results. The search text lives in the ViewModel (survives rotation; not app restarts).
- **Over:** a search box always shown above the list (takes room on every visit for a rarely used feature);
  a separate search screen (an extra screen and navigation for the same list); Material 3's `SearchBar` component
  (built for a suggestions dropdown we don't have, and its API has changed between releases); searching at every
  keystroke (wasted queries while typing a word); keeping the note input visible (two text boxes, and with the
  keyboard open it eats half the space the results need).
- **Why:** the Android-standard pattern (Gmail, Keep, Settings), and the whole feature stays in two new files
  (`ui/SearchBar.kt`, `ui/SearchHighlight.kt`) with small edits to the notes screen.
- **Known limits:** list cards show 8 lines, so a match further down a long note isn't visible in the list
  (the note still appears; tap to read it). Highlighting ignores case for every alphabet, a little wider than the
  database; it only ever marks extra letters in notes that already matched.
- **Revisit if:** long notes are common (then show a snippet around the first match).

## 52. Full-text search (FTS): not now; when and how (decided while you were away; review)
- **Chose:** no FTS table yet. Written down for later:
- **When it becomes worth it:** search takes noticeably long (more than ~100 ms, likely somewhere past 10-20k
  notes, or long transcripts from voice notes), or you want results ranked by relevance instead of by date.
- **How it would be added:** a Room `@Fts4(contentEntity = Note::class)` entity over `text` (an "external content"
  table: Room keeps it in sync with triggers, and the text isn't stored twice). This changes the schema, so it
  needs a new database version with a migration (an auto-migration if Room generates the FTS table and triggers,
  otherwise a hand-written one that creates them and fills the index with `INSERT INTO notes_fts(notes_fts)
  VALUES('rebuild')`), plus a migration test. Only the session owning the schema may add it.
- **Catch for Trace's notes:** FTS matches whole words and word *prefixes* (`kitab*`), not text in the middle of a
  word, so "eetin" would stop finding "meeting"; and its default tokenizer has no Hindi rules. The better fit would be
  SQLite's FTS5 with the `trigram` tokenizer (any substring of 3+ letters, with an index), but Android's built-in
  SQLite doesn't promise FTS5. That would mean shipping SQLite inside the app (`androidx.sqlite:sqlite-bundled`,
  about 1 MB per CPU type), which is a bigger change than the index itself. Measure before choosing.
- **Revisit if:** the "When" above happens.

## 53. Test libraries: JUnit in the app module, AndroidX Test for tests on the phone (decided while you were away; review)
- **Chose:** `junit:junit` 4.13.2 for the app's PC-side unit tests (`app/src/test`, already used by `:speech`), and
  `androidx.test:runner` 1.7.0 + `androidx.test.ext:junit` 1.3.0 (Google Maven) for tests that run on the phone
  (`app/src/androidTest`, started with `./gradlew connectedDebugAndroidTest`). Neither is ever part of the app.
- **Over:** Robolectric (runs Android code on the PC, but uses its own SQLite build, so it wouldn't prove the
  phone's SQLite behaves; and it's a large download); no phone test at all (the search SQL is built at run time,
  so nothing else runs it against the real SQLite before you use it).
- **Why:** the standard pair, small, from Google's own repository.
- **Revisit if:** more phone tests appear (then perhaps Room's `room-testing` for migration tests, already a follow-up).
