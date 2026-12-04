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
