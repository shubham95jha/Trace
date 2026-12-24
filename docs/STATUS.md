# Trace status

Read this instead of the chat history. The coordinator updates it at every merge.
Decisions: `docs/DECISIONS-INDEX.md` (one line each), details in `docs/DECISIONS.md`.

Last updated: 2026-12-24 22:10, main at 67a1f79 (DB v15). **Installed on Trace dev 24 Dec 22:02** (backup
`trace-dev-db-backup-2026-12-24-2202`, 38 notes, checks ok): main 67a1f79. It is a **test build with "unsure words" switched on** (not committed; main has it off). Plan:
`docs/design/roadmap-100x.md`; the plan for improving what exists is on `claude/app-functionality-improvements-a499bc`.

**Night of 23-24 Dec:**
- **Gemma garbled numbers on the phone's GPU in long prompts; now full precision (805).** 30 made-up questions with
  ~2,350-token prompts, on the Pixel: 20/2/8 with 17 invented numbers before, 29/0/1 with none after. **Every Ask score
  before this was measured on the PC only.** Four old conversation summaries with suspicious numbers are to be redone.
- **Five ways to lose work fixed (800-804):** ticks undone by an open note (reproduced on the phone), a failed
  "Transcribe again", recordings without a note, emptied voice notes, bin + Undo. Not yet re-tried on the phone.
- **Ask (740-745):** titles before the text, "did I already...?", a tappable Tasks source. Capture test 98 -> 101 of
  102; the 45 real questions unchanged at 29/6/10. None of the misses is a search miss.
- **Measured, not built:** decoding with the user's own words (780-781): 0.05 points better at best.
- **Still to do on the phone:** install the Ask merge, load Gemma once (slow first load), redo the four summaries, re-try
  the fixes, a 10-minute unsure-words run, remove the "zz" test items, and set `stay_on_while_plugged_in` back to 0 (it
  is still 7).
- **On a branch, waiting for the user:** memory profile (760-768, `claude/memory-profile-aa991e`, DB v16). It found
  nothing to propose in the 16 current typed notes.
- **On Trace dev since 24 Dec 22:02 (main 67a1f79, build number 1502, unsure words on in that build):** Undo and Redo
  (806), "Ask" greyed out instead of hidden (807), the data-loss fixes (800-804, 820-825), full precision on the GPU (805).
  The phone now refuses older builds: merge main into a branch first; never use `install -d`.
- **Step 2 of the improvement plan merged (826-829), not installed on Trace dev:** a third app, "Trace test"
  (`app.trace.android.trial`, made-up notes only, on the phone); `scripts/install-dev.py`, the safe way to install Trace dev;
  a fast "daily" build of Trace dev (opens in 0.18 s instead of 0.56 s, measured on Trace test). **Don't install the daily
  build** before the user says yes and Gemma and speech have run in such a build.
- **Known, not fixed:** text typed into an open note is lost if the app is killed before it leaves the screen.
- **Checked on the phone 24 Dec:** nothing missing after the upgrade; the tick fix; Undo/Redo with Gboard; voice note, X, Undo;
  Ask (4 s). Summaries 12, 104, 116, 127 redone: invented numbers like 13625 are gone, but 127 still ties an amount to the
  wrong thing.
- **Not checked yet:** lock-screen note, writing a digest again, the long unsure-words run (the phone was too hot).
- **Heat:** four long summaries in a row took the phone to 46.7 C (thermal status 4) and slowed Gemma from 9 to 3 tokens/s.
  Do one or two at a time.

**Merged since 22 Dec 22:00 (phone checks still open for all of it):**
- Actions on ticked search results, combined Share, "Ask about these" (640-646).
- Corrections written "name:- ..." split into one line per speaker (630-638).
- Editable note titles and several images per note, DB v14 (620-629). Home as a grid of cards (690-697).
- Tasks as their own thing, DB v15: Tasks screen, widget, reminders, "Make checklist" (660-679), then the app shortcut,
  "Make task" in more places and the widget's midnight change (722-727).
- AI filter for the notification watcher, off by default (680-689): 90 % precision, 96 % recall on 165 made-up messages.
- Morning card on Home, 5 am to noon (700-709).
- Emoji guard on every Gemma prompt (720-721): the crash was reproduced and fixed on the PC, not yet tried on the phone.
- Capture test (710-719) and the Ask fixes it led to (730-739): Ask 86 -> 98 of 102 made-up questions, search top 3
  91 of 93; the user's 45 real questions unchanged at 29 right / 6 partly / 10 wrong.
- **Measured, not used:** Qwen3-ASR 0.6B (650): 57.5 % WER against 30.0 % for IndicConformer, and 18x slower.

**Merged 22 Dec:** Ask freeze + native abort fixes (550–556); task lists in Ask + Always-fix dialog (560–566);
offline General chat, ⋮ → "Chat with Gemma (no notes)" (570–576); 👍/👎 answer ratings, ⋮ → Answer ratings, pulled
by `review-sync.py feedback` (580–586); unsure words, DB v13 word scores, own CTC decoder behind
`UnsureWords.ENABLED = false` (540–543, release APK +36.7 MB); unified timeline, ⋮ → Timeline (600–607); new look in
Material 3 Expressive, dynamic colour + optional "Trace ink" (610–619). **Measured, not built:** memory cards
(590–592: Ask 29 → 26/28, 16 % of cards wrong).

## On main
- **Notes:** text notes, edit, delete with Undo, "Save to Trace" in the text-selection menu and share sheet.
- **Voice notes (DB v3):** English/Hinglish with Hinglish Swift via sherpa-onnx; audio kept, ▶ to play.
- **Conversation mode (DB v4):** long recording in a foreground service, or import an audio file. Hindi
  transcript with IndicConformer. Speaker labels: "Me" from voice enrollment, others via diarization (clustering
  0.9; a voice split inside one window is rejoined; minor speakers join a main one at similarity ≥ 0.5, else "?";
  on the PC the 42-min recording now gives 3 main speakers, matching the user). Crash recovery of `.wav.part`.
- **Transcript punctuation:** sentence breaks, "?", digits; "Show exact model text" keeps the original.
- **Screenshot import + OCR (DB v5):** ML Kit Latin + Devanagari; manual import, auto-import off by default.
- **Search:** keyword (FTS-style LIKE with escapes) plus meaning-based (EmbeddingGemma 2), combined with RRF.
  Vectors live in a separate rebuildable `vectors.db`, not backed up.
- **Ask your notes:** Gemma 4 E2B via LiteRT-LM 0.20.1; streamed answer with tappable references; says so when
  the notes don't have the answer.
- **Models screen:** imports speech and AI models from a folder the user picks (checksums checked).
- **Backup:** encrypted backup/restore, nightly automatic backup (keep 7), Markdown export.
- **App lock:** fingerprint/screen lock, lock after a timeout, FLAG_SECURE.
- **Conversation summaries (DB v6):** Gemma writes an English summary after transcription (chunk, then merge);
  shown on the card and screen, searchable, exported, backed up. Empty until the Gemma model is imported.
- **Share:** ⋮ → Share sends a note or conversation (summary + transcript) to any app, e.g. Claude/ChatGPT; starts
  with a short context block and ends with an empty "Ask:" line (#210–214). On Trace dev since 7 Dec evening.
- **Notification watcher:** off by default (group chats included once on, #127); catches requests in allowed messaging apps with an offline rule-based
  detector, stores them in its own `inbox.db` (not backed up), evening reminder opens "Requests to review".
- **Search tiers + loose Roman matching:** exact keyword matches first, meaning-only under "Related"; very short
  notes need similarity ≥ 0.75; Roman queries match loose spellings (tamatar/tamaatar) and Devanagari text.
- **Ask:** answers in the question's language, always in Roman letters; sees much more of long conversations plus
  their summary; longer answers for detail questions.
- **Conversation types (DB v7):** "Hindi conversation" (IndicConformer, default) or "English meeting" (Hinglish
  Swift), for recording and import.
- **In-app correcting (DB v8):** long-press a line → Correct, ▶ replays it; Trace diffs old vs new (loose Roman)
  and offers "Always fix this" / "Only here"; personal fix list ("My fixes"); originals kept; corrections survive
  "Transcribe again" (#168). PC scorer `transcript-score` + `scripts/corrections-export.py`. Decisions 160–170.
  **v9 (#171–174):** "Who said this?" in the Correct box (`correctedSpeaker`), fix-list delete/switch redoes every
  conversation, "Always fix this" previews first, ⋮ → Redo summary, Markdown export asks "My corrections" or "What
  the model heard"; the scorer folds hai/he and nhi/nahi (Trace 31.1 %, Google 54.0 %, Recorder 49.0 % on 0:00–4:36).
- **Upgrade safety:** `MigrationChainTest` upgrades every schema version (incl. the real Trace's v1→v3 history) to
  the newest; `OldBackupRestoreTest` restores a v3-era backup into current main (decisions 190–193).
- **Privacy review:** `docs/design/security-review-2026-12.md`; small fixes in decisions 200–205 (import notification
  without file name, unencrypted-export warning, #4 wording). Phone checks: `P-privacy-phone-checklist.md` (P1 ML Kit →
  Play services matters; if it talks, #205 recommends accepting). Findings 7 and 11 later. Finding 1 (QA's
  backup password written on the PC) is the user's action.
- **Keep your place (#230–235):** the note list position and the audio spot survive the lock screen and an icon
  tap. On Trace dev since 8 Dec (phone checks: `lost-place-handover.md`).
- **Ask this note (#236):** ask Gemma about the open note only. On Trace dev since 8 Dec 01:12; not tried on the
  phone yet.
- **Everyday words never automatic fixes (#246):** ~90 common words (subah, time, ghar…) are only remembered as
  suggestions; "Always fix this" on one lists every line; My fixes flags old automatic rules on them ("check it").
  On Trace dev since 8 Dec 01:12. The user deletes "subah → subash" and "taim → time peak" (MY-TASKS 19, note 86).
- **Speaker cut (#220–224):** a short reply inside a long speech piece gets its own line (the English friend chat
  came out all "Me"). Hindi still recognises whole pieces and splits the text by word times, so the words are
  identical to before (car 00:00–07:00 WER unchanged on the PC); English recognises each stretch. PC replay: friend
  Me + 1, brothers Me + 1, car 3 main speakers (only at diarization 0.8, #222). On Trace dev since 8 Dec 01:36.
  Phone check (#224) done 8 Dec: the friend chat is now "Me and 1 other".
- **Privacy findings 7 and 11 (#260–262):** every Trace text box asks the keyboard not to learn (set once in
  TraceTheme); LiteRT-LM's unused Play delivery components are stripped (APK −16 KB). ML Kit's usage events sit
  queued in Trace dev, never sent (finding 2 / #205 evidence). On Trace dev since 01:36; phone check: `dumpsys
  input_method` shows imeOptions with 0x1000000.
- **Measured, not built:** the audio between lines holds 1 of 116 dropped words (#250, `scripts/gap-audio.py`).
- **UI refresh from the 2 Dec mockup (#270–304, 8 Dec morning; not on the phone yet):** `docs/design/ui-refresh.md`.
  Home: calmer theme, "What's on your mind?" box + quick buttons (Voice note, Conversation, Screenshot, Ask), rows
  with kind icon, title, 2-line preview and one meta line, "Processing…" for the conversation being worked on, a
  "Today: N older notes related to …" banner (0.72 floor, a guess). Notes open for reading (tap text or ✎ to edit),
  conversations show title, Summary, Transcript; "Related" (up to 3, 0.72 floor, logcat `TraceRelated`) under both.
  Ask is a chat: bubbles, source cards, follow-ups kept on screen (each answered alone), mic for the question,
  clear loading/missing-model states, answer readable by uiautomator (#296). One title per conversation everywhere.
- **Remind me (#310–314):** ⋮ → Remind me on notes and conversations (in 3 h, 7 pm, 9 am, pick a time), WorkManager
  (can be minutes late), chip to cancel, private notification (title only), opens through the app lock; "Task found
  → Add reminder?" banner on text/voice notes via the watcher's detector.
- **Backup failure warning (#305–307):** a missing folder, lost access or full storage stops the nightly backup at
  once and posts one notification per night; red problem card on Automatic backups (also its own screen).
- **Quick ways in (#308–309, #319):** long-press shortcuts "New note" (capture box focused), "Record a
  conversation", "Ask your notes"; Quick Settings tile "Record conversation" (opens Conversation mode). All behind
  the app lock.
- **"No backup since …" (#317–318):** automatic backups on but nothing saved for 3+ days → red card and at most one
  notification a day (checked when Trace comes on screen).
- **Review fix (#320):** an open note saves its text whenever Trace leaves the screen (shortcuts restart the app).
  The half-typed capture box and Correct box are kept too since #330–331 (below); still open: "last night"/"no
  password" card wording.
- **Night 8→9 Dec fixes (#247, #321–331):**
  - **Split-line corrections (#247, user "ok" on note 89):** when "Transcribe again" splits or merges a corrected
    line, the corrected words follow it; any that can't be placed show as a card ("See" → put back on a line).
  - **Ask in dark mode (#321)** is readable. **Search (#322–323)** shows each letter at once and searches after a
    pause, off the main thread.
  - **My fixes (#324–326):** on the home ⋮ menu too. The everyday-word check folds spellings (taaim). Fixes are keyed
    from their words when used, so 25 fixes made stale by #172's spelling fold match again. Automatic fixes on
    everyday words wait until "Always" confirms them, so subah→subash and sirph→bas are paused until confirmed.
  - **Remind me (#327–329):** after midnight the choices are named for the day they ring ("This morning (9 am)").
    The note's back arrow says "Back" while reading. "Ask this note" says "I couldn't find that in this note."
  - **Drafts (#330–331):** half-typed text in the home capture box and in the Correct box survives a shortcut, a
    reminder tap or Recents. A Correct draft is never saved or learned until Save.
  - Phone-checked on 542f3ba (QA, 9 Dec ~00:40): My fixes on the menu, taaim flagged, the split-line card on the
    brothers chat, Ask this note (tent found on the brothers chat; "couldn't find" on the English meeting), keyboard
    no-learn flag, reminders on time, no crashes. #327–331 are installed but not tried on the phone yet.
- **Note-100 requests (MY-TASKS 25, 9 Dec morning):** checklists: "[ ] "/"[x] " lines you tick in any note, ☑ button
  in the editor, boxes on the home list and in Markdown, review-sync pull reports ticks (#332–334). Long-press to
  select notes → Delete with one Undo, or Pin; Pinned section on top; Pin/Unpin in ⋮ too (schema v10, #335–339).
  Attach an image in Ask: ML Kit text as context, cited [image], "Save to Trace" (OCR only, no vision; #430–434).
  On Trace dev since 05:20; not tried on the phone yet (`#task Try tonight's new things`).
- **Night 9→10 Dec (#350–352, #370–389, #450–459, #480):**
  - **Hindi model bake-off (#350–352):** IndicConformer 600M, Omnilingual and Qwen3 all worse on the car clip (PC 36.3 %
    vs 47.9–78.9 %); nothing built. Word aligner no longer crashes on a word with no letters (#351).
  - **Images (#370–378, schema v11):** one image per text note (picker, zoom, "Text in the image", searchable, backed up,
    exported); Gemma writes a title and key details for screenshots; screenshots ≤ 2 min apart with ≥ 90 % same words
    fold as "N similar"; OCR reads side-by-side blocks row by row (PC: row text 27/27 vs Gemma vision 23/27 vs column
    text 20/27). "Look at the picture" (vision) waits for the phone check of handwriting and Devanagari digits.
  - **To-dos and digest (#380–389):** "Suggested reminders" from a conversation's summary (8 of 9 right on 5 real
    summaries; never automatic); "On this day" Home card; ⋮ → Daily digest (on demand; nightly opt-in while charging).
  - **Error log (#450–459):** crashes, caught failures and Android exit records in `no_backup/error-log/` with a
    default-deny word filter; ⋮ → Error log; `review-sync.py pull`/`errors` copy it to `local-audio/error-logs/`.
    Phone-checked: `am crash` → exactly one "Trace crashed".
  - **Triage of the user's 25 ideas (#480):** what is built next and what is skipped.
  - **Morning 10 Dec (not on the phone yet):** voiceprint bake-off: CAM++ stays, 4 candidates worse or slower; the family
    recording's "Speaker 3" is probably the user split off, so expect Me + 2 (#360–365). Open loops measured, 35 items
    for the user to judge, likely to fail the bar (#470–471). Search filters (type, date, language) and "Ask about these"
    (results or one #tag, #460–467). Widget (Note, Voice; titles only while the lock is off), "New note" tile, and an
    add-only lock-screen note card (#410–417).
- **Extra modules:** `:ai-bench` (`app.trace.aibench`, measuring app), `:recognizer-probe` (`app.trace.probe`,
  Google recognizer test; not adopted).

## On branches (not merged yet)
Nothing finished is waiting (23 Dec 23:50). Three sessions are working overnight, each on its own branch:
- `ask-real-misses` (740-759): the 16 real questions Ask doesn't get right yet.
- `memory-profile` (760-779): memories proposed from typed notes, approved by the user. Measured first; the only
  session allowed to change the schema (v16).
- `decode-own-words` (780-799): Hindi beam search with the user's own words and names. Measured first.

**Next:** the unsure-words phone test (pinned note; no line has word scores yet, so it hasn't been run), then decide
whether to switch it on.

## Needs testing on the phone
Detailed steps: shared notes folder `QA-overnight-report.md`, plus the A–G and AI checklists.
- [x] Conversation crash recovery, speech models "Ready", AI model import, meaning-based search across languages,
  Ask (first load 32 s, then ~3 s; answers 2–8 s; 2.5–2.7 GB while answering), manual screenshot import + OCR,
  backup with images, on-phone tests 10/10 — QA, 6 Dec (details: `QA-overnight-report.md`)
- [x] Nightly backup: first file appeared 7 Dec 02:32 (80 MB); the user has since deleted the QA folder
- [ ] App lock settings, F checklist 1–16, incl. Ask screen locked — **user** (QA is walking you through it)
- [ ] Ask: rotate while an answer streams; screenshot zoom, auto-import, 10-image crash safety — **user**
- [x] Voice tests (QA, 7 Dec): Hinglish voice note works, ~25 % words wrong (names, English words); enrollment passes;
  correcting saves and teaches the fix list. **Bug:** user and Subhash both labelled "Me": fixed on the PC (#215–219, clustering
  back to 0.8 + a main-speaker bar for long recordings; narrow margin). On Trace dev since 8 Dec; check: re-import
  `qa-subhash-talk.wav` and the car recording on the phone. Stronger voiceprint model = download, needs the user's OK (#219).
- [ ] Live recording in Conversation mode, 1–2 min with someone — **user**
- [x] Speaker labels on the 42-min recording, on the phone (542f3ba, 9 Dec 00:44 import): Me 103 lines, Speaker 1 58,
  Speaker 2 176, Speaker 3 40, "?" 11, so Me plus 3 others as expected. Transcription took at most 19 min and the English
  summary about 3 min (529 words). Trace dev used 3.2 GB PSS while summarising.
- [ ] Summaries on the phone: speed, memory, quality on a real conversation (`S-summary-phone-checklist.md`)
- [ ] Notification watcher: access screen, detection on real WhatsApp messages, evening list (`W-watcher-phone-checklist.md`)
- [ ] New on main, not on the phone yet: search tiers + loose Roman matching, Ask in Roman letters with longer
  context, English meeting type, retuned speaker labels (re-run the 42-min recording)
- [ ] Damaged-backup / non-backup-file restore messages (JVM-tested only)
- [ ] **Real Trace upgrade, v3 → current** (only with the user's OK, given at the time; PC-proven parts: decision #192).
  Never uninstall or clear either app; Trace dev is not involved.
  1. In the real Trace: ⋮ → Back up now, and ⋮ → Export as Markdown; copy both files to the PC (the safety net).
     Note the number of notes the backup message shows. (If its menu has no "Back up now", that build predates
     backups (built before commit 9441862 on 5 Dec): the Markdown file is then the only copy, and step 5 is skipped.)
  2. Install the release build over it: `adb install -r app-release.apk` (no uninstall, no `-d`). Check the APK's
     certificate SHA-256 is `3c7a788c…103765` (#18) first, or Android refuses the update.
  3. Open Trace: it opens without a crash (Room ran the migration and its schema check on the phone's SQLite). Same
     number of notes; spot-check an edited note, a Devanagari note, and an old voice note: ▶ plays its recording
     (an old name without ".wav").
  4. Settings kept: no new backup password asked on "Back up now"; Automatic backups still shows the folder; the next
     night's file appears there.
  5. Restore the step-1 backup into the upgraded app: the preview must say every note is already in Trace (0 to add).
     Cancel or confirm: either way nothing is duplicated (#41, #190).
  6. Speech models still "Ready" without re-importing; record a short voice note: it transcribes in the release build
     (the sherpa-onnx R8 rule, #35). If the AI models are imported into the real Trace later: one search and one Ask
     answer (the LiteRT-LM rule, #95).

## Needs the user
- **Real Trace stays on its current build** until the phone tests pass and the app is usable day to day (user, 6 Dec:
  "we can first make the app usable then make the push"). Only then upgrade `app.trace.android`, with their OK.
- **Back up the release key** `%USERPROFILE%\.android\trace-release.jks` and its password somewhere off this PC
  (decision #18). Not done yet as of 2026-12-06. Without it, updates to the real Trace can't be installed over it.
- Review decisions marked "review" in the index (they plan to tonight).
- Change Trace dev's QA backup password when convenient; delete `Download/TraceDevQA` after testing.

## Next
Goal: **usable day to day, then upgrade the real Trace** (user, 6 Dec). Roadmap, in order:
1. **Answers from the phone inbox** (each night the user plugs in): act on `#review` answers.
   **Transcript baseline done 7 Dec:** the user corrected 00:00–07:00 of the car conversation in the app (30 of 38
   lines, 1154 words). Word error rate: Trace 33.0 %, Trace+fix list 32.4 %, Google 55.4 % (00:00–04:36), Pixel
   Recorder 51.0 % (02:25–04:36). Scores in `local-audio/corrections-score-2026-12-07/` (private). The rest of the
   recording is not needed; a later held-out stretch only if we measure a clean-up step.
2. **Better transcripts:** scoring and in-app correcting are on main (v8/v9, decisions 160–174). Corrected text reaches
   search, vectors, Ask and Share (checked). Gemma clean-up measured 7 Dec and **rejected** (#167: WER 31.5 → 33.7 %,
   18 words fixed vs 41 broken). Most remaining errors are small dropped words no text clean-up can recover;
   the fix list (30.9 %) is the path that works. Gemma as approve/decline suggestions also rejected (11–19 % right
   vs a ~67 % bar). Error breakdown (#245): real WER 26.6 % once script/format artefacts are removed; wrong words
   46 %, dropped 38 %, extra 9 %, names only 4 % (so no word-boosting test); errors cluster in quiet, short turns. Note: `tools/summary-bench` needs a JDK 25 toolchain that the main checkout doesn't find offline.
3. **Phone checks still open:** speaker labels on the 42-min recording after the retune, Ask number check (#180) on
   the GPU, watcher with real messages, voice tests (Hinglish notes, enrollment, live conversation).
4. **Daily-use readiness pass** before the real Trace upgrade: one week of the user using Trace dev for real notes;
   fix whatever annoys them; check battery, storage (models 2.9 GB) and the nightly backup.
5. **Upgrade the real Trace** (v1/v3 → current) with the user's OK; back up the release key first.
6. **Big ideas program (user approved all 10 plus downloads, 9 Dec ~01:00; no login/licence clicks, no INTERNET).**
   Each idea goes to the chat that knows that part of the app, at most 4 working at once, with one schema change at a
   time. Order:
   - Wave 1: better Hindi speech model (350–359, trace-speech-engine; adopt only if real WER drops ≥ 2 pt) and a
     stronger voiceprint model (360–369, trace-conversation, #219).
   - Wave 2: AI screenshot notes + hiding near-duplicate screenshots (370–379, schema) and a daily/weekly digest,
     "on this day" and to-dos → Remind me suggestions (380–389).
   - Later: people pages (390–399, schema), database encryption with SQLCipher (400–409: design + PC prototype
     first, back up before migrating, schema last), home-screen widget / quick capture (410–419), live transcript
     (420–429) and Play Store readiness (440–449).
   - Full table: `NIGHT-PLAN.md`; plan vs built: Trace dev note "#result Trace: the plan vs what's built".
7. Optional later: live transcript with Google's recognizer (75–79; user, 7 Dec: "no need for now"); a debug "Review" screen with OK/Change buttons
   if editing notes proves clumsy; per-piece language switching if the English meeting button isn't enough.

## Night routine (phone review inbox, approved 7 Dec)
**Night 9 Dec (night lead, 00:00–):** installs on Trace dev 00:29 (542f3ba) and 01:07 (38daa7f), each after a pull
and a DB backup (`trace-dev-db-backup-2026-12-09-night/`, `-0107/`); QA phone checks on 542f3ba passed; the
42-min recording re-imported (Me + 3). Pushed note 105 (#result plan vs built + 10 big ideas); the user approved all 10.
**Night 8 Dec (night lead, 01:00–):** two installs on Trace dev (01:12 ae18b34, 01:36 3daf787), each after a pull
and a DB backup (`trace-dev-db-backup-2026-12-08-night2/`, `-night3/`). Pushed notes 86 (#task subah/taim), 87–88
(#result night summary), 89 (#review split-line fix), 90 (#task 10-min checks). The phone stayed locked, so no screen
checks. Log: `NIGHT-PLAN.md`.
**Done 8 Dec ~01:00:** pulled 3 answers (voice tests done, #100 OK, "say when to upgrade" marked done without an
explicit go-ahead, so the real Trace stays put), cleared them, DB backup `trace-dev-db-backup-2026-12-08-night/`,
waited for the screen to sleep, installed main 88b83ac (keep-your-place, speaker fix, Share context, privacy;
v9 intact), pushed the day summary (notes 81–83) and 2 checks (84 speaker fix, 85 keep-your-place).
**Installed 7 Dec ~21:15:** Share context, groups on, privacy fixes (backup `trace-dev-db-backup-2026-12-07c/`).
**Done 7 Dec (evening):** pulled 12 answers (8 decisions OK, groups wanted → #127, Share context → summary chat,
no live transcript, `Download/TraceDevQA` deleted), cleared them, DB backup `trace-dev-db-backup-2026-12-07b/`,
installed v9 (migration ran), pushed the `2026-12-08` batch (10 reviews, notes 67–76).
**Done 7 Dec (morning, ~10:20; the folder name says 08 by mistake):** pulled (no answers yet), cleared the `#correct` notes, saved Trace dev's DB to
`local-audio/trace-dev-db-backup-2026-12-08/`, installed v8 (migration ran, 19 inbox notes kept). The
`2026-12-08` review batch is held until today's 8 reviews get answers.
**Trace dev now holds the user's own work** (`#review` answers, `#correct` transcript edits). Never clear or
uninstall it: no `pm clear`, no first-run tests on it, `connectedAndroidTest` only with the leave-installed flag.
Pull the inbox (`review-sync.py pull`) before any risky install.
Trace dev (only) is the user's review inbox. Notes tagged `#review` (answer "OK" / "change: …"), `#task` (⏱ minutes +
where), `#result`, `#correct mm:ss–mm:ss` (transcript stretches; private, from `local-audio/`). Batches are prepared in
`local-audio/review-outbox/<date>/` (gitignored). When the user says "plugged in":
1. `scripts/review-sync.py pull` → act on answers → `clear` processed notes → `push` the next batch (~8 reviews/night,
   phone tests as ~10-min missions). The debug-only hook lives in `app/src/debug/` (merged; first batch of 27 notes pushed 7 Dec).
   **Error log (#450–459):** the pull also copies Trace dev's error log to `local-audio/error-logs/<date>/`; at each plug-in read `errors.txt` (new entries are printed) and fix what it shows.
2. QA upgrade-installs the newest Trace dev (never during a transcription; mCallState 0 before taps) and runs checks.
3. Results go back as `#result` notes by morning. `MY-TASKS.md` stays the master list; `#task` notes mirror it.

## Working limits
At most 4 chats working at once. Heavy output (logcat, build logs) goes to files, not chat.
