# Trace status: what is true now

Only "now" belongs here, in at most 5 KB: at every merge the lead chat replaces lines and removes finished ones, and never
adds a log. How each part works: `docs/map/`. Merging, night routine, review inbox: `docs/COORDINATOR.md`.

**Last updated:** 24 Dec 2026, 00:40. Main is cc73a84 plus docs. Database version 15.

**Installed on Trace dev:** main as of 23 Dec 23:22, without decisions 800–805 (backup `trace-dev-db-backup-2026-12-23-2322`,
33 notes, checks ok). It is a **test build with "unsure words" switched on**; main has `UnsureWords.ENABLED = false`.
**Real Trace:** still its build of 5 Dec (database version 3), until the user says go.

**Focus (user, 16 Dec):** Ask and transcription first, until they are really usable day to day. Roadmap:
`docs/design/roadmap-100x.md`.

## On main
Everything in `docs/map/` is built and on main. Numbers worth knowing:
- **Ask, on the PC:** 98 of 102 made-up questions (the rules were tuned on those). The user's 45 real ones: 29 right, 6 partly,
  10 wrong.
- **Search:** the right note is in the top 3 for 91 of 93 questions.
- **Hindi transcripts:** about 27–35 % of words wrong, depending on the recording and the scoring.
- **A 42-min recording on the phone:** at most 19 min to transcribe, about 3 min to summarise, 3.2 GB of memory
  (a bit slower and 0.7 GB more since Decision 805).
- **Notification AI filter** (off by default): 90 % precision, 96 % recall on 165 made-up messages.

What was measured and not used is under "Dead ends" in each map. Read that before proposing a model or an idea.

## On branches
- `claude/ask-real-misses-2c55eb` (740–759), **still working** on the 16 real questions Ask gets wrong: prompt wording (title
  first), tasks as a source, people's names. Changes `AskPrompt`, `TaskLists`, `TaskSources`, `AskViewModel`, the Ask bench.
- `claude/memory-profile-aa991e` (760–779), waiting for a merge: memories proposed from typed notes, off by default. **It takes
  database version 16**, so the next schema change is 17 and starts after this merge.
- `claude/app-functionality-improvements-a499bc`: only a plan (improve-what-exists.md). Waits for the user's yes.

The maps don't cover these yet: whoever merges one adds its lines. Old, don't build on them: `ask-note-answer`, `fix-keys`.

**Next free decision numbers: 820–829** (806–809: lead chat, 810–819: these docs). To see if a branch took them meanwhile:
`git grep -hE '^## 82[0-9]' $(git for-each-ref --format='%(refname)' refs/heads) -- docs/DECISIONS.md`

## Needs testing on the phone
How to test: `docs/PHONE.md`. Steps per feature: decisions 295, 384, 533, 556, 566, 576, 586, 607, 629, 646, 679, 689,
696, 709, 721 and 727.
- [ ] Merged since 22 Dec: Tasks (screen, widget, reminders, "Make task"), editable titles and several images per note,
  card grid on Home, actions on ticked search results, "name:- …" lines split per speaker, morning card, timeline,
  General chat, answer ratings, notification AI filter.
- [ ] Emoji guard: ask Gemma about a note full of emoji (fixed on the PC, never tried on the phone).
- [ ] Unsure words: "Transcribe again" on one conversation; no line has word scores yet. The user has a pinned note, but
  **first install a build with Decision 801**: before it, a failed run deletes the old lines and the corrections in them.
- [ ] After the next install: Decision 800 (steps in the decision), and whether Ask still feels fast enough (805).
- [ ] App lock checklist, 16 points, also Ask while locked. **user**
- [ ] Ask: rotate while an answer streams. Screenshots: zoom, auto-import, 10 images at once. **user**
- [ ] A live recording in Conversation mode, 1–2 min with someone. **user**
- [ ] Summary quality on a real conversation. **user**
- [ ] Notification watcher on real WhatsApp messages, and its evening list. **user**
- [ ] Messages for a damaged backup or a wrong file (tested only on the PC).

## Needs the user
- **Say when to upgrade the real Trace** (steps in `docs/PHONE.md`). They want the app usable day to day first (6 Dec).
- **Back up the release key** `%USERPROFILE%\.android\trace-release.jks` and its password somewhere off this PC. Without
  it, the real Trace can never be updated again. Not done as far as we know.
- **Review decisions** marked "review" in `docs/DECISIONS-INDEX.md`.
- Change Trace dev's QA backup password when convenient.

## Next
1. Merge and install what's under "On branches". Then the improvement plan, if the user says yes.
2. The unsure-words phone test, then decide whether to switch it on.
3. A test of microphone and phone placement: many Hindi errors sit in quiet, short turns.
4. "Waiting for" lists, if the memory profile works.
5. Fine-tuning the Hindi model once there are about 2 hours of corrected audio (Decision 508; 19 minutes so far).
6. A week of daily use, fix what annoys the user, then the real Trace upgrade.

Approved by the user on 9 Dec and not started: database encryption, live transcript, Play Store readiness. Decided against:
Decision 480's list and "Not doing" in the roadmap.
