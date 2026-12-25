# Trace

Trace is a fully on-device "second brain" Android app (Kotlin, Jetpack Compose, Room) for the user's Pixel 9: notes,
voice notes, Hindi conversation recording with speaker labels, images with OCR, keyword and meaning-based search, "Ask
your notes" with Gemma, conversation summaries, tasks and reminders, a notification watcher, app lock and encrypted
backups. It is for personal use now, and may go on the Play Store someday.

## Start here: one map, then work
This file is all the background you need. Don't read other docs or whole code files "to understand the project": that
used to eat a chat's context before its first edit. No brief from another chat? See first whether a running session already
has your job: `sed -n '/^## On branches/,/^## Needs/p' docs/STATUS.md`. Then open the **one** map for what you're changing
(two if it spans two):

| Your task touches | Read first |
|---|---|
| Ask, General chat, Gemma prompts, answer ratings | `docs/map/ask.md` |
| Keyword or meaning-based search, search filters, indexing | `docs/map/search.md` |
| Recording and importing conversations, voice notes, speakers, people, summaries | `docs/map/conversations.md` |
| Hindi transcript quality, correcting lines, My fixes, unsure words | `docs/map/transcripts.md` |
| Home, note screen, cards, selection, sharing, checklists, widgets, capture, look | `docs/map/home-and-notes.md` |
| Tasks, reminders, morning card, timeline, digest | `docs/map/tasks.md` |
| Images on notes, screenshots, OCR | `docs/map/images.md` |
| Notification watcher | `docs/map/watcher.md` |
| Database, migrations, backup, restore, export | `docs/map/data-and-backup.md` |
| A new screen, app lock, privacy, error log, models, manifest, modules | `docs/map/app-and-privacy.md` |
| Measuring on the PC, test sets, scores | `docs/map/benches.md` |
| Anything on the phone (adb) | `docs/PHONE.md`, before the first adb command |
| Merging, installing, planning, starting sessions (lead chat) | `docs/STATUS.md`, `docs/COORDINATOR.md` |

In a path, `…` stands for the folders between: `app/…/ask/` is `app/src/main/kotlin/app/trace/android/ask/`, `ai/…/` is
`ai/src/main/kotlin/app/trace/ai/`, `speech/…/` is `speech/src/main/kotlin/app/trace/speech/`. Tests: same package under
`src/test/kotlin/`.

**Then read just in time.** Start editing once you know which lines change. A small change needs one map and about 40 KB of
code. Look at callers, tests and neighbouring features when you reach them, not up front. For a wide question ("where is
this used, and how?") send an Explore agent: only its answer fills your context. Look things up when you need them:
- **What's merged, installed, being worked on or next:** `docs/STATUS.md`.
- **Why it's built this way:** maps give decision numbers, often as a range. Read the titles first, then print only the
  one or two you need (Git Bash):
  `grep -E '^\| 55[0-6] ' docs/DECISIONS-INDEX.md`
  `awk -v a=552 -v b=552 '/^## [0-9]+\. /{n=$2+0;p=(n>=a&&n<=b)} p' docs/DECISIONS.md`
  To search: `grep -i <word> docs/DECISIONS-INDEX.md`. Never read either file whole (650 KB and 50 KB).
- **Code:** list a file's functions first, then read only the lines you need:
  `grep -nE '^ {0,4}[a-z ]*(fun|class|object|interface) ' <file>`
  Never read the biggest ones whole (ConversationActivity, NotesScreen, Conversations, AskParts, AskViewModel, Backups).
- `docs/design/`: only the section a map sends you to. `docs/history/` and `docs/REVIEW-GUIDE.md`: not for starting work.

## The user
- Knows Java, JavaScript and basic Python, not Kotlin or Android. Claude writes the code. Explain every choice in
  plain terms, compare the options and give an honest opinion. Don't agree just to be polite.
- In chat and in phone notes, name a note by its title and write "Decision 101", never "note 95" or "#101".
- The user has delegated most decisions. Log each one at the end of `docs/DECISIONS.md` (the index is rebuilt at the merge):
  `## N. Title (decided while you were away; review)`, then the bullets **Chose:**, **Over:**, **Why:** and **Revisit if:**,
  a line or two each. Leave the brackets out if the user decided it. N: from the range in your brief, or the next free
  ten in `docs/STATUS.md`.

## Hard rules
- **No INTERNET permission, ever.** Models are copied over USB and imported in the app.
- **Three apps on the phone:**
  - "Trace dev" (`app.trace.android.debug`, debug build) is where all testing happens, but it also holds the user's
    own work: transcript corrections, review answers, ratings and daily notes. **Never clear it (`pm clear`),
    uninstall it or run first-run tests on it.** Install only as an upgrade (`adb install -r`), after pulling the
    review inbox and backing up its database. A build signed with a different debug key can't upgrade it, so never
    "fix" that by uninstalling.
  - "Trace" (`app.trace.android`, release build) is the user's real app with real notes. Never install over it,
    uninstall it or clear it without the user's explicit OK, given each time.
  - "Trace test" (`app.trace.android.trial`) holds only made-up notes. Install, clear and break it freely; try every new
    version here first.
- **Never run `connectedAndroidTest` without** `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`.
  Without that flag it uninstalls the app and wipes its notes and models.
- **Before any tap on the phone, `mCallState` must be 0** (a tap once answered the user's call). See `docs/PHONE.md`.
- **Ask before any download.** Say what it is and how big. Skip anything behind a login or licence click.
- Never read or print the keystore password from `%USERPROFILE%\.gradle\gradle.properties`. Never enter PINs or
  passwords on the phone.
- **Never commit:**
  - `local-audio/` (the user's personal family recordings and transcripts; treat them as private);
  - `local-models/`;
  - `speech-test/` and `test-audio/` (read-only test data; don't modify them either);
  - any secrets.
- Don't touch the phone's `/data/local/tmp/trace-test`.
- **Side sessions** (every chat except the lead chat, also one the user opened directly): commit on your own branch,
  don't merge or push, and report the branch and hash. The coordinator merges. Only one session changes the Room schema
  at a time; the brief says which one.
- **At most 4 chats working at once.** Keep heavy output (logcat, build logs, screenshots) in files and give only
  conclusions in chat.

## Build and test
- **A new worktree doesn't build until you copy two gitignored things** from the main checkout:
  `cp ../../../local.properties . && mkdir -p speech/src/main && cp -r ../../../speech/src/main/jniLibs speech/src/main/`
- **While working, run only the tests you touched:** `./gradlew --offline :ai:testDebugUnitTest --tests 'app.trace.ai.ask.*'`
  or `./gradlew --offline :app:testDebugUnitTest --tests '*tasks*'`.
- **Before you commit code:** `bash scripts/heavy.sh 4 ./gradlew --offline test assembleDebug assembleRelease > <file> 2>&1`
  (starts once 4 GB are free; also use it for Gemma on the PC, 3, and Hindi training, 2). It can take more
  than 10 minutes, so run it in the background, then `grep -E "^e: |FAILED|BUILD" <file>`. Docs only: not needed.
- **Modules:** `:app`; `:speech` (sherpa-onnx); `:ai` (LiteRT-LM, all the Ask and search logic); `:ai-bench` and
  `:recognizer-probe` (measuring apps). PC benches: `tools/`, `scripts/`.

## Briefing a sub-agent or a side session
- Give the goal, its map file, the exact files and functions, what's already ruled out, and what to send back (short).
  Tell it not to read STATUS.md or DECISIONS.md.
- General-purpose agents get this file by themselves. **Explore agents don't:** name the map in the prompt.
- A side session also needs its decision number range, whether it may change the schema, and what "done" means.

## Keep these docs small
- When you change how something works, fix its map in the same commit: a line or two, replacing what's outdated.
- Maps and STATUS.md say what is true now, at most 5 KB each. The story and the reasons go in `docs/DECISIONS.md`.
- No line numbers, dates of work, or install logs in maps. `python scripts/check-docs.py` checks sizes, links, code names
  and decision numbers. Run it; no need to read it.
