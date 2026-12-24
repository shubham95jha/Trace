# Trace status: what is true now

Only "now" belongs here, in at most 5 KB: at every merge the lead chat replaces lines and removes finished ones, and never
adds a log. How each part works: `docs/map/`. Merging, night routine, review inbox: `docs/COORDINATOR.md`.

**Last updated:** 24 Dec 2026, 21:00. Main is ad76d41 plus docs. Database version 15.

**Installed on Trace dev:** main a8df21a since 24 Dec 00:35, so without the Ask changes 740–745 (backup
`trace-dev-db-backup-2026-12-24-0035`, 37 notes, checks ok). It is a **test build with "unsure words" switched on**; main has `UnsureWords.ENABLED = false`.
**Real Trace:** still its build of 5 Dec (database version 3), until the user says go.

**Focus (user, 16 Dec):** Ask and transcription first, until they are really usable day to day. Roadmap:
`docs/design/roadmap-100x.md`.

## On main
Everything in `docs/map/` is built and on main. Numbers worth knowing:
- **Ask, on the PC:** 101 of 102 made-up questions (the rules were tuned on those). The user's 45 real ones: 29 right, 6
  partly, 10 wrong. On the phone, 30 made-up ones with long prompts: 29 right, no garbled numbers since 805.
- **Search:** the right note is in the top 3 for 91 of 93 questions.
- **Hindi transcripts:** about 27–35 % of words wrong, depending on the recording and the scoring.
- **A 42-min recording on the phone:** at most 19 min to transcribe, about 3 min to summarise, 3.2 GB of memory
  (a bit slower and 0.7 GB more since Decision 805).
- **Notification AI filter** (off by default): 90 % precision, 96 % recall on 165 made-up messages.

What was measured and not used is under "Dead ends" in each map. Read that before proposing a model or an idea.

## On branches
- `claude/app-functionality-improvements-a499bc` (820 and up), **working**: five more fixes against losing work and a
  free-space check, which the user approved. The rest of its plan (improve-what-exists.md) waits for the user's yes.
- `claude/memory-profile-aa991e` (760–768), waits for the user: memories proposed from typed notes, off by default. It found
  nothing to propose in 16 notes. **It takes database version 16**: the next schema change is 17, after this merge.

The maps don't cover these yet: whoever merges one adds its lines. Old, don't build on them: `ask-note-answer`, `fix-keys`.

**Next free decision numbers: 840–849** (806–809: lead chat, 810–819: these docs). To see if a branch took them meanwhile:
`git grep -hE '^## 84[0-9]' $(git for-each-ref --format='%(refname)' refs/heads) -- docs/DECISIONS.md`

## Needs testing on the phone
How to test: `docs/PHONE.md`. Steps per feature: decisions 295, 384, 533, 556, 566, 576, 586, 607, 629, 646, 679, 689,
696, 709, 721 and 727.
- [ ] Merged since 22 Dec: Tasks (screen, widget, reminders, "Make task"), editable titles and several images per note,
  card grid on Home, actions on ticked search results, "name:- …" lines split per speaker, morning card, timeline,
  General chat, answer ratings, notification AI filter.
- [ ] Emoji guard: ask Gemma about a note full of emoji (fixed on the PC, never tried on the phone).
- [ ] Next time the phone is here (lead chat): install main, load Gemma once (slow first time), redo four summaries with
  suspicious numbers, re-try 800–804, a 10-minute unsure-words run ("Transcribe again"), remove the "zz" test items, set
  `stay_on_while_plugged_in` back to 0.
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
1. The phone steps above, then what's under "On branches", then the improvement plan if the user says yes.
2. Decide whether to switch unsure words on.
3. A test of microphone and phone placement: many Hindi errors sit in quiet, short turns.
4. "Waiting for" lists, if the memory profile works.
5. Fine-tuning the Hindi model once there are about 2 hours of corrected audio (Decision 508; 19 minutes so far).
6. A week of daily use, fix what annoys the user, then the real Trace upgrade.

Approved by the user on 9 Dec and not started: database encryption, live transcript, Play Store readiness. Decided against:
Decision 480's list and "Not doing" in the roadmap.
