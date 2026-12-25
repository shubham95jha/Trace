# Phone checks: what the script does, and what stays unproven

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
`python scripts/trace-test.py <command>`; add a check's name to repeat only that one. Times measured on 25 Dec, without waiting for a warm phone; unticked = not all of it passed on the last build.

| | Command | Minutes | What it checks |
|---|---|---|---|
| [x] | `first` | 4 | 3 minutes transcribed, the percentage climbs, the notice opens it (860, 862, 863). **Crash: stop, install nothing.** The others refuse to run until it passed |
| [x] | `check` | 2 | menu screens, write, undo, find, delete |
| [x] | `search` | 4 | results open at the line, find box, image text, task, saving (850-853) |
| [x] | `back` | 6 | Back to the same place, bin, rotation, black screenshot, opening from outside (854) |
| [x] | `images` | 2 | text recognition, attached and as a screenshot |
| [x] | `widgets` | 1 | both real widgets, in a box inside Trace test |
| [x] | `reminders` | 2 | task and note reminder, Done, a reminder during an edit |
| [ ] | `features` | 5 | checklist, tasks, "Make tasks" twice, titles, selecting, timeline filter |
| [x] | `ask` | 8 | sources, answer goes on, memory freed, bin, emoji, ratings, leaving mid-answer (855, 721, 556) |
| [x] | `chat` | 2 | follow-up question, "Ask your notes instead" |
| [ ] | `photo` | 3 | Gemma leaves when memory is short; Trace closed behind Android's picker; a photographed Hindi bill (899, 932, 372). The bill is in the gallery only meanwhile |
| [x] | `requests` | 3 | the three buttons, day, Undo, filter off (841-843) |
| [x] | `evening` | 7 | sorted before the reminder; only reminded while Trace is busy (840). Not below 30 % battery: the app reads the real battery, a PC test covers it |
| [x] | `fixes` | 2 | "Always fix this" reaches a voice note (865) |
| [x] | `record` | 5 | microphone refused, voice note, 1 minute during a transcription, redo summary (861, 864, 866) |
| [x] | `record-long` | 8 | the same with 6 minutes: the models leave memory |
| [x] | `resume` | 6 | import 25 minutes, force-stop past half, goes on (860) |
| [x] | `resume-end` | 9 | its transcript is complete |

**Open on 25 Dec, faults in the app** (details: the checks' own words):
- `select_in_the_search`: Back closes the search and keeps the ticks (646 says the opposite).
- `make_a_checklist`: Undo isn't saved until you leave the note, in 2 of 5 tries (665).
- `hindi_bill`: the total comes out as 1699 or 1700. `price_on_a_tilted_bill`: is each item next to its own amount (970)? Not run yet.
- Not a check: a summary in the background was held back for its whole 5 minutes (920: 1,463-2,233 MB free, 2,500 needed); opening Trace wrote it.

A group stops at its next tap when a real finger touches the screen.
A run cut off (cable, PC)? `python scripts/trace-test.py restore`. The test messages stay in the notification shade under
"Shell": swipe them away. Trace dev's watcher, if on, may list "Shell" under Apps; it stays off there.

## Nothing the user must do
What only a person or Android's own screens can show, and the nearest thing the script checks instead. **Optional**, if it comes up anyway:
| Not proven | Checked instead |
|---|---|
| Android's fingerprint and PIN sheet | `back`: the lock covers a note and Ask, then the same screen is back (Decision 886) |
| A transcript notice on a really locked phone | `first`: marked private, opens its conversation |
| The tile and "New note" on the real lock screen | `back`: the card itself, over the unlocked phone |
| Real people talking: speakers, summary, suggested reminders | speech measured on the PC; `first`, `record` with one made-up voice |
| Asking by voice; a tap on [1] in the text; the outline of the line | `ask`: typed, turned and scrolled during the answer, opened from the source card |
| Auto-import of real screenshots | `images`: ten images on one note, zoom, a made-up screenshot |
| Whether "For you" is right for real messages | `requests`, `evening` with made-up ones |
| The widget and morning card after a real midnight; the look, light and dark | `widgets`; the morning card's rules: PC tests |

## Older checks: where each one went
| Decisions | Now |
|---|---|
| 295, 556 | `ask`. Not tried: voice, a photo in Ask |
| 384 | needs a real talk: optional |
| 533, 566 | right answers from real notes: measured on the PC; tasks in Ask: `ask`; "Always fix this": `fixes` |
| 576, 586, 721 | `chat`, `ask`. Not tried: 👎 with a right answer |
| 600-607 | `back`, `features`. Not tried: filters by person and date |
| 620-629, 640-646 | `features`; many images: `images`; backup: PC tests. Not tried: moving images, Share to another app |
| 660-679, 722-727 | `features`, `widgets`, `reminders`; overnight: optional. Not tried: long press on the app icon, "Line changed in note" |
| 680-689 | `requests`, `evening`; real messages: optional |
| 690-709 | morning card's rules: PC tests; look: optional |
| Damaged backup, wrong file | PC tests; choosing a file needs Android's own screen |
| 10-minute unsure words | not in Trace test: a build from main has unsure words off. For the lead chat, on Trace dev |

## What the script can't see
- Colours: the outline of a found line, the marked word, a tinted task.
- Android's own screens: file and photo picker, notification shade, home screen, quick tiles. Trace test's helper
  (`app/src/trial/`) does what a tap there would send (Decision 880).
- One voice saying one sentence is easier than a real talk: `resume` proves nothing about quality.
