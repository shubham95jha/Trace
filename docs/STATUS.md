# Trace status: what is true now

Only "now" belongs here, in at most 5 KB: at every merge the lead chat replaces lines and removes finished ones, and never
adds a log. How each part works: `docs/map/`. Merging, night routine, review inbox: `docs/COORDINATOR.md`.

**Last updated:** 26 Dec 2026, 22:25. Database version 15.

**Installed on Trace dev:** the fast "daily" build (829) of main 834e50c, since 26 Dec 22:23, build number 1502 (backup
`trace-dev-db-backup-2026-12-26-2223`, 37 notes, checks ok). Built with **unsure words on** (one uncommitted line,
`UnsureWords.ENABLED = true`); main has it off. Every new build for Trace dev needs both.
**Trace test** (`app.trace.android.trial`, made-up notes) is on the phone too: try new versions there first (826).
**Real Trace:** still its build of 5 Dec (database version 3), until the user says go.

**Focus (user, 16 Dec):** Ask and transcription first. Roadmap: `docs/design/roadmap-100x.md`.

## On main
Everything in `docs/map/` is built and on main. Numbers worth knowing:
- **Ask, on the PC:** 101 of 102 made-up questions (the rules were tuned on those). The user's 45 real ones: 29 right, 6
  partly, 10 wrong. On the phone, 30 made-up ones with long prompts: 29 right, no garbled numbers since 805.
- **Search:** the right note is in the top 3 for 91 of 93 questions.
- **Hindi transcripts:** about 27–35 % of words wrong, depending on the recording and the scoring.
- **A 42-min recording on the phone:** at most 19 min to transcribe, about 3 min to summarise, 3.2 GB of memory
  (a bit slower and 0.7 GB more since Decision 805).

What was measured and not used: "Dead ends" in each map. Read that before proposing an idea.

## On branches
The holiday plan (`docs/design/holiday-plan.md`) says which chat owns which files. Main's app code is on Trace dev, also
964 (summaries in the background) and 974 (Hindi heard twice, 18 % longer), except 958 (background summaries from
1,900 MB free): that is in Trace test first, for two nights.

Being worked on (neither changes the database):
- "One Settings screen, shorter menus" (900–909): `ui/`, `reminders/`, `timeline/`, `TasksActivity`, `WatcherSettingsActivity`.
- "Correct a short stretch, not every line" (910–919): `ConversationActivity`, `Conversations`, `correction/`.

Waiting:
- `claude/memory-profile-aa991e` (760–768), waits for the user: memories proposed from typed notes, off by default. It found
  nothing to propose in 16 notes. **It takes database version 16**: the next schema change is 17, after this merge.

Whoever merges one adds its lines to the maps. Old, don't build on them: `ask-note-answer`, `fix-keys`.

**Next free decision numbers: 990–999** (809: lead chat; 840–989: the holiday plan). To see if a branch took them:
`git grep -hE '^## 99[0-9]' $(git for-each-ref --format='%(refname)' refs/heads) -- docs/DECISIONS.md`

## Needs testing on the phone
How to test: `docs/PHONE.md`. Steps per feature: decisions 295, 384, 533, 556, 566, 576, 586, 607, 629, 646, 679, 689,
696, 709, 721 and 727.
- [ ] Merged since 22 Dec: Tasks (widget, reminders, "Make task"), titles and several images per note, card grid, actions on
  search results, "name:- …" lines split per speaker, morning card, timeline, General chat, ratings, AI filter.
- [ ] Emoji guard: ask Gemma about a note full of emoji.
- [ ] The lock-screen note. Never try a full phone or a damaged database on Trace dev.
- [ ] 964, 958: a summary written while Trace is closed, and Trace not closed over it (`dumpsys activity exit-info`). The job
  runs, but every try on 27 Dec found too little memory; Google's own AI holds about 3 GB.
- [ ] In the fast build, not tried yet: a long real conversation.
- [ ] App lock checklist, 16 points, also Ask while locked. **user**
- [ ] Screenshots: zoom, auto-import. **user**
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
1. The phone steps above, then what's under "On branches", then the improvement plan if the user says yes.
2. Unsure words passed on the phone (25 Dec): stays on in Trace dev unless the user objects; off on main.
3. A test of microphone and phone placement: many Hindi errors sit in quiet, short turns.
4. "Waiting for" lists, if the memory profile works.
5. Fine-tuning the Hindi model once there are about 2 hours of corrected audio (Decision 508; 19 minutes so far).
6. A week of daily use, fix what annoys the user, then the real Trace upgrade.

Approved by the user on 9 Dec and not started: database encryption, live transcript, Play Store readiness. Decided against:
Decision 480's list and "Not doing" in the roadmap.
