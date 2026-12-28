# Holiday plan: 25 Dec 2026 to 4 Jan 2027

**Your ask:** a work plan for the holiday, while your Claude limit counts double. All times are yours (IST).
**Status on 25 Dec, 12:45:** you said yes ("Start all three") and used the reset at about 02:30. Rows 1 to 6, 9, 10, 12 and 15 are
done and merged. Trace dev has them since 09:28, except the bug hunt's second round, which is being checked. Row 13: the long
training is ready for tonight. The microphone test (4) still needs the phone next to the laptop for an hour.
[The phone checks](holiday-phone-checks.md) went through a whole round in Trace test without a crash. Next: the new order below.

## Changed on 25 Dec, about 03:50: transcription first

You said that transcription has to be right first, then the summary, and that you have little time for testing.

| # | Work | Needs you? | Starts |
|---|---|---|---|
| 12 | **Hindi transcripts: a fair test.** Nearly everything was measured on one 15-minute car recording. Unscripted Hindi conversations from the internet, with transcripts written by people, show how good Trace really is | You said yes to 26 GB | done (940–947) |
| 13 | **Hindi transcripts: teach the model.** Trace's own speech model learns from such conversations. Your corrected lines are the final exam and are never trained on | One tap: may I fetch the model file? And tonight: laptop open, charger in | long run done: better on public calls, worse on your lines, so it stays out (977). Three short trials against invented words helped too little (981); the longer night you chose helped more, but not enough, so training on this material ends (983) |
| 14 | **Summaries that get what was meant.** Checked on real conversations. New to try: the bigger Gemma, which is on this PC already, and letting Gemma hear the audio | no | done: neither the test calls (957) nor your real conversations (960) gave a version that beats today's. Background summaries may now start with less free memory (958, in Trace dev since 27 Dec) |
| 15 | **The story of Trace,** to read when you have time: [the diary](../story/diary.md), and chapters about how it came to this | no | done, the diary goes on |

- **The second look (9):** two rounds on 25 Dec. The first fixed 20 bugs. In the second, all six suspected bugs were real, and the
  screens that were only skimmed had a few more (922–926). Small points left: its list for the next phone round.
- **New, belongs to 13:** in noisy whole calls the voice detector throws words away before the speech model hears them. Built: hearing twice (974).
- **New, small, goes with 14:** a summary that waited for free memory gets a second try by itself, not only when you open Trace.
  First we measure how much memory is free on a normal day.
- **Done, in Trace dev since 27 Dec:** 7 (Settings, 900-904) and 8 (easier correcting, 910-916). **Moved back:** 11 (photos).
- **Less for you:** the chats try things in Trace test and with public audio. What only you can do is at the top of
  `MY-TASKS.md`; everything else there is optional now.

## Your list of 29 Dec: eight points

| # | Work | What exists already | Order |
|---|---|---|---|
| 16 | **Hindi transcripts, top priority.** Word choices from the sound, and the sound decides about doubtful fixes | Underlines on unsure words | running |
| 17 | **Ask that thinks along.** First your real questions that went wrong, then more context | 29 of 45 right | now |
| 18 | **Summaries** that use names, tasks and what was agreed | Six ways tried without gain (955-960); goes with 20 and 21 | after 17 |
| 19 | **Notifications:** only what is meant for you and needs doing | Rules plus Gemma, measured on made-up messages only | now |
| 20 | **Who is speaking, from what is said** ("Rahul, tum batao"): proposed as a name, you confirm | Voices known by sound, "Sounds like Papa?" | when a place is free |
| 21 | **Tasks from a conversation:** a real promise, not talk; you confirm or dismiss | "Suggested reminders" under the summary, with "Make task" | with 20 |
| 22 | **Gemma looks at pictures** (was row 11) | Reads the text in a picture | when a place is free |
| 23 | **Images anywhere in a note,** between the paragraphs, in one editor | Images in their own section | when a place is free |
| 24 | **The real Trace gets the newest version,** with all your notes | Real Trace is of 5 Dec. You decided on 29 Dec: Trace for daily use with everything in it, Trace dev for building and testing, Trace test goes once the move is checked | rehearsed on the PC and in Trace test first (lead chat) |

**Before 24, a new row 25: the backup carries everything.** Today it leaves out settings, reminders on notes, answer ratings, drafts and your own voiceprint,
and a note that is in both apps keeps only one side's corrections. The real Trace also needs a button that hands your corrections to the PC: without them
the Hindi work can't be measured any more. This row takes the next free place.

At most four chats work at once, so 20 to 23 follow as places get free. During a recording there is no text yet (Trace writes it
afterwards), so 21 suggests right after the transcript. Suggesting while you still talk needs live transcription: a later step.
Only one chat may change the database at a time: 16 and 23 may both need it.

## In short

1. **You get two full budgets:** one when you use your free reset today, and a fresh one on Tue 29 Dec. This plan needs
   only a small part of one.
2. **So usage no longer limits us. Your phone and your time to try things do.** I'd spend the extra on finishing and
   checking what Trace already has, not on new features.
3. **By 4 Jan:** steps 3–7 of [the improvement plan](improve-what-exists.md) are built and tried on Trace test, and the
   microphone settings are tested. If nothing crashes until then, the real Trace can be upgraded from 8 Jan.

## The budget

| When | What you have |
|---|---|
| Now, until you use the reset | The last 5 % of this week (95 % was used on 25 Dec, 00:45) |
| **By Fri 25 Dec, 13:29** | **You use the free reset** (Settings → Usage). It clears the weekly and the 5-hour limit |
| From the reset to Tue 29 Dec, 12:30 | A full weekly budget; what you use counts half |
| Tue 29 Dec, 12:30 to Mon 4 Jan, 05:30 | A fresh one; what you use counts half until the offer ends |

- **Going to bed before the week reaches 100 %? Use the reset first.** Otherwise the chats stop during the night, and a
  night of work is worth more than the last 5 %.
- **After the reset, your usual rules are back:** chats stop at 90 % of the 5-hour limit, and at most 4 work at once.
- **How I sized it:** since Tuesday, about 29 pieces of work used 95 % of a doubled week, so about 3 % each (your other
  chats are in that number too). That gave 35–50 % for these 9 pieces. **It was too high:** rows 1–3, with the largest
  piece, took about 3 % together. The whole plan is probably nearer 15 %.
- **If the reset gets missed:** the same plan starts on Tue 29 Dec at 12:30. It still fits, but with no days to spare.

Source for the dates and rules: [Claude's help page](https://support.claude.com/en/articles/19096155-holiday-2026-usage-promotion).

## What gets done, in this order

| # | Work | What you'd notice | Size | Starts |
|---|---|---|---|---|
| 1 | Evening Requests (step 3) | The list is sorted when the 21:00 reminder comes; a request becomes a task in one tap | small | at once |
| 2 | Open at the exact line (step 4) | A search result or Ask source opens where the words are; Back returns to where you were. First fix: text typed into an open note survives a crash | large | at once |
| 3 | Transcribing never starts over (step 6, first half) | Finished parts are kept, real progress, a notice when it's ready or has failed | medium | at once |
| 4 | Microphone test (step 8, first half) | Possibly better transcripts | small | phone evening 1, once 1 is done |
| 5 | Phone checks without you (rest of step 2) | At most 8 "please try this" checks left for you | medium | after 1 |
| 6 | Ask: no dead ends, less waiting (step 5) | General questions get a next step; coming back to Ask is instant | medium | after 2 |
| 7 | One Settings screen (step 7) | The ⋮ menu goes from 17 items to about 6 | medium | after 1 and 2 |
| 8 | Correct a short stretch, not every line (step 6, second half) | It opens where you stopped, plays the line, and "This line is right" moves on | medium | after 2 and 3 |
| 9 | A second look at all code written since 22 Dec | Nothing, if all is well | medium | last |
| 10 | Images in the chat with Gemma, text only (you asked for it on 25 Dec) | The same image button as in Ask. Gemma gets the text the phone reads in the picture | small | with 6 |
| 11 | Can Gemma look at a photo itself? A test with about 20 of your photos | Nothing at first. If it passes: a "Look at the picture" button in Ask and the chat | medium | after 6 and 10 |

**Why this order**
- **1, 2 and 3 start together** because they don't touch the same files. 6, 7 and 8 change the same screens as 2, so they
  wait for it.
- **The microphone test moves up from last place.** It's the only cheap idea left for better transcripts, and if a
  setting helps, your holiday recordings already profit. It may also find nothing.
- **The second look is new.** About 17,800 lines of code (tests included) came in within three days. That much new code has
  bugs nobody has met yet, and checking it is what spare budget is good for.

## Calendar

| Days | The chats | You |
|---|---|---|
| Fri 25 – Sun 27 Dec | 1, 2 and 3, then 5 | The reset, by 13:29 today. Phone evening 1 (Fri or Sat): open checks of the fast build, the 10-minute unsure-words run, the microphone test |
| Mon 28 – Wed 30 Dec | 6, 7, 8 and 11 | Phone evening 2 (Mon): 1–3 on Trace test, then on Trace dev; your 45 real questions scored on the phone. By then, about 20 photos for 11 |
| Thu 31 Dec – Fri 1 Jan | 9, on the PC only, no installs | Nothing |
| Sat 2 – Sun 3 Jan | Fixes from 9, and from what you report | Phone evening 3 (Sat): the rest on Trace test, then the holiday's last install on Trace dev |
| Mon 4 Jan, 05:30 | The offer ends. Nothing is left half-finished | |
| From Fri 8 Jan | | Upgrade the real Trace, if the fast build had no crash in its first two weeks. Needs your backup and your OK |

## What I need from you

Since the change above, only 1 to 3 matter. 4 to 6 are optional.

1. **Today:** the reset, and a yes to this plan or what you'd change. Your yes covers rows 1–9. It doesn't cover the real
   Trace, any download, or the memory profile.
2. **Three phone evenings,** about 2 hours each (my guess): phone plugged in and unlocked, PC on. You don't have to sit there. For the
   microphone test, put it next to the laptop in a quiet room with the sound on.
3. **Copy the release key and the project to a USB drive** (10 minutes, items 10 and 31 in MY-TASKS.md). If I could pick
   only one thing, it would be this. If the PC dies and the key with it, the real Trace can never be updated again.
4. **Tap 👍 or 👎 under Ask's answers,** and type the right answer after a 👎. The last round of work on your 45 real
   questions didn't get more of them right (Decisions 740–745). New real questions show what to fix next.
5. **About 20 photos for row 11** (5 minutes; without them, free photos from the internet will do): photos you'd really ask about, in an album called "Gemma test" on your phone.
   They stay there. On the phone evening you ask about them in Trace test and tap 👍 or 👎 (about 15 minutes, my guess).
6. **Optional:** correct one 5-minute stretch of a conversation once row 8 is on Trace dev (about 45 minutes).

## What I'd leave out, even with budget to spare

- **New features.** Timeline, tasks and the morning card are 2–3 days old. Use them first. The one exception is images in
  the chat with Gemma, because you asked for it (10 and 11).
- **The memory profile** stays on its branch. It found nothing to propose in your 16 typed notes.
- **Database encryption.** Just before your real notes move is the worst time for it: a mistake there costs notes. Better
  after the upgrade. Nothing in this plan changes the database.
- **Live transcript and Play Store.** You said the first isn't needed for now, and the second has no hurry.
- **More speech models, or a bigger Gemma.** Measured, no gain.

**If budget is left, and it will be,** in this order: fixes for what you report; timing the home screen with 1,000
made-up notes; automatic screen tests on the PC (a 240 MB download, so I'd ask first). Unused budget is fine too.

## Done on 4 Jan when

- a search result and an Ask source open at the line, and Back returns to the results;
- an interrupted transcription goes on where it stopped;
- Requests are sorted when the reminder comes;
- ⋮ has at most 7 items;
- none of the 45 questions got worse, also on the phone;
- the chat with Gemma reads the text in an image, and we know whether Gemma can look at photos;
- at most 8 phone checks are waiting for you, and Trace dev has had no crash since 25 Dec.

---

## For the chats

**Who does what:** the chat that wrote this plan starts the chats and follows them. The lead chat merges, installs, uses the
phone, and is the only one that asks the user about those. Three of these chats plus the lead chat make four, so 4 and 5
wait for a free place.

**In every brief:** read the step and its appendix rows in `improve-what-exists.md` (its line numbers are old: search by
name). No database change, no download. Phone only for 4 and 5, when the lead chat gives you the turn. Edit only your
own files; if you need another row's file, ask first. **Commit after every finished part, because the limit can stop a chat
at any moment.**

Paths are under `app/…/` unless they say otherwise.

| # | Map | Files it owns while it runs | Decisions |
|---|---|---|---|
| 1 | `watcher.md`, `tasks.md` | `watcher/` | 840–849 |
| 2 | `home-and-notes.md`, `conversations.md` | `ui/`, `conversation/ConversationActivity.kt`, `ask/AskActivity.kt`, `ask/AskParts.kt`, `timeline/`, `people/`, `tasks/TasksActivity.kt`, `reminders/Reminders.kt` | 850–859 |
| 3 | `conversations.md` | `speech/…/ConversationTranscriber.kt`, `conversation/Conversations.kt`, `conversation/ConversationService.kt`, `conversation/ConversationModeActivity.kt`, `voice/TranscriptionQueue.kt` | 860–869 |
| 4 | `transcripts.md`, `benches.md` | `voice/VoiceRecorder.kt` (also: does a phone call record as silence?) | 870–879 |
| 5 | `docs/PHONE.md` | `scripts/trace-test.py` | 880–889 |
| 6 | `ask.md`, `search.md` | `ask/`, `chat/`, `ai/`, `ui/NotesViewModel.kt`, and `ai/…/ask/` in the `:ai` module | 890–899 |
| 7 | `app-and-privacy.md`, `home-and-notes.md` | `ui/NotesScreen.kt`, `ui/NoteCards.kt`, `reminders/`, `timeline/`, `tasks/TasksActivity.kt`, `watcher/WatcherSettingsActivity.kt`, the new Settings screen | 900–909 |
| 8 | `transcripts.md`, `conversations.md` | `conversation/ConversationActivity.kt`, `conversation/Conversations.kt` | 910–919 |
| 9 | the map of each part it reads | reads everything; fixes only once 6–8 are merged | 920–929 |
| 10 | `ask.md`, `images.md` | those of 6: the same chat builds it | 930–934 |
| 11 | `ask.md`, `images.md`, `docs/PHONE.md` | those of 6, once 6 and 10 are merged | 935–939 |
| 12, 13 | `transcripts.md`, `benches.md` | `scripts/transcript-eval/`, `scripts/public-hindi/` (new), `tools/transcript-score/` | 940–954 |
| 14 | `conversations.md`, `benches.md` | `ai/…/summary/`, `tools/summary-bench/` | 955–964 |
| 15 | none | `docs/story/`; the diary belongs to the chat that wrote this plan | none |

**Left over from 1:** taps on Requests are kept for only 2 days, so "at least half gets a task or a Done" can't be measured
over a week. A few weekly counters in the watcher's settings file would do it (numbers only, no database change).

**Found on the way, for 9:** on 25 Dec at 02:19 Android closed Trace dev for low memory while a background job was loading
Gemma on the GPU (2.1 GB in use then). Which job isn't confirmed; the nightly one is a guess. Worth looking at: checking
for free memory before any background work with Gemma.

**Row 11 is a test first.** Decisions 373 and 374: on printed pages Gemma did better with the text (27 of 27) than looking at
the picture (23), so looking is for pictures with little or no text. Only in Trace test until it passes; the photos stay on
the phone. Write the bar down before measuring: right answers (the user judges), seconds per answer, memory, and whether
Android closes the app. The model file already has the part that looks at pictures, so no download.

`Conversations.kt` goes from 3 to 8, and `NotesScreen.kt` from 2 to 7: the later chat starts from main after the merge.
