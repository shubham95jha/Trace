# Phone checks: what the script does, and the 8 that are left for the user

Every check that was waiting on 25 Dec (holiday work: Decisions 840-844, 850-855, 860-866; older: 295-727). **Only in Trace
test.** Read `docs/PHONE.md` first. The script was written without a phone: a first FAILED can be the script's mistake.
Tick a line when it passed; delete this file when all are done.

## Before
Phone unlocked, on USB. Silent, except for the test messages' own sound; `--sound` after `record` plays a Hindi sentence on the PC.
Trace test filled earlier already? `top-up` instead of `fill` keeps its notes, models and clips.
`fill` empties Trace test, its models too, so it comes before `models`. Versions from the branch the lead chat chose:
1. `./gradlew --offline :app:assembleTrial -Ptrial.slow`, then `python scripts/trace-test.py install`
2. `python scripts/trace-test.py fill`, then `python scripts/trace-test.py models` (3 GB)
3. `./gradlew --offline :app:assembleTrial`, then `python scripts/trace-test.py install` (the fast build: this is the one to test)

## The commands, in this order
`python scripts/trace-test.py <command>`; add a check's name to repeat only that one. Times are estimates.

| | Command | Minutes | What it checks |
|---|---|---|---|
| [ ] | `first` | 3 | 3 minutes transcribed, the percentage climbs, the notice opens it (860, 862, 863). **Crash: stop, install nothing.** The others refuse to run until it passed |
| [ ] | `check` | 2 | menu screens, write, undo, find, delete |
| [ ] | `search` | 4 | results open at the line, find box, image text, task, saving (850-853) |
| [ ] | `back` | 4 | Back to the same place, bin, rotation, black screenshot, opening from outside (854) |
| [ ] | `images` | 2 | text recognition, attached and as a screenshot |
| [ ] | `widgets` | 2 | both real widgets, in a box inside Trace test |
| [ ] | `reminders` | 2 | task and note reminder, Done, a reminder during an edit |
| [ ] | `features` | 3 | checklist, tasks, titles, selecting, timeline filter |
| [ ] | `ask` | 8 | sources, answer goes on, memory freed, bin, emoji, ratings, leaving mid-answer (855, 721, 556) |
| [ ] | `chat` | 2 | follow-up question, "Ask your notes instead" |
| [ ] | `requests` | 3 | the three buttons, day, Undo, filter off (841-843) |
| [ ] | `evening` | 10-25 | sorted before the reminder at 60 %, only reminded at 20 % (840) |
| [ ] | `fixes` | 2 | "Always fix this" reaches a voice note (865) |
| [ ] | `record` | 7 | microphone refused, voice note, 1 minute during a transcription, redo summary (861, 864, 866) |
| [ ] | `record-long` | 14 | the same with 6 minutes: the models leave memory |
| [ ] | `resume` | 8 | import 25 minutes, force-stop past half, goes on (860) |
| [ ] | `resume-end` | 8 | its transcript is complete |

A run cut off (cable, PC)? `python scripts/trace-test.py restore`. The test messages stay in the notification shade under
"Shell": swipe them away. Trace dev's watcher, if on, may list "Shell" under Apps; it stays off there.

## For the user: 8, each at most 2 minutes
- [ ] **App lock.** Turn it on, open a note, leave for longer than the lock time, come back: first the lock, then the same
  note. The same with Ask open. (Your PIN: the script never types one.)
- [ ] **Transcript on a locked phone.** Lock the phone while Trace transcribes. The notice shows only date and length; tap it
  and unlock: that conversation opens.
- [ ] **Note from the lock screen.** Phone locked: pull down, "New note", write a word, save. It's in Trace after unlocking.
- [ ] **Talk with someone for 1-2 minutes** in Conversation mode. Later: are the speakers right, is the summary true, and does a
  suggested reminder make sense?
- [ ] **Ask by voice.** Tap the microphone, ask something, send. While the answer comes, scroll and turn the phone. Then tap a [1]
  in the text: the note opens at that line, which has an outline.
- [ ] **Photos.** In a note, pick 10 images at once and zoom into one. Turn on auto-import, take a screenshot: it appears in Trace.
- [ ] **One evening with real messages.** Go through the list at 9 pm. Were the right ones "For you"?
- [ ] **Next morning.** The evening before: Tasks widget on the home screen, a task for tomorrow. In the morning it's on the widget
  without opening Trace, and the morning card is on top of Home. Do the cards look good, light and dark?

## Older checks: where each one went
| Decisions | Now |
|---|---|
| 295, 556 | `ask`; voice, turning and scrolling: user. Not tried: a photo in Ask |
| 384 | user (talk with someone) |
| 533, 566 | right answers from real notes: measured on the PC; tasks in Ask: `ask`; "Always fix this": `fixes` |
| 576, 586, 721 | `chat`, `ask`. Not tried: Stop in the chat, 👎 with a right answer |
| 600-607 | `back`, `features`. Not tried: filters by person and date |
| 620-629, 640-646 | `features`; many images: user; backup: PC tests. Not tried: moving images, Share to another app |
| 660-679, 722-727 | `features`, `widgets`, `reminders`; overnight: user. Not tried: long press on the app icon, "Line changed in note" |
| 680-689 | `requests`, `evening`; real messages: user |
| 690-709 | look and morning card: user; its rules: PC tests |
| Damaged backup, wrong file | PC tests; choosing a file needs Android's own screen |
| 10-minute unsure words | not in Trace test: a build from main has unsure words off. For the lead chat, on Trace dev |

## What the script can't see
- Colours: the outline of a found line, the marked word, a tinted task.
- Android's own screens: file and photo picker, notification shade, home screen, quick tiles. Trace test's helper
  (`app/src/trial/`) does what a tap there would send (Decision 880).
- One voice saying one sentence is easier than a real talk: `resume` proves nothing about quality.
