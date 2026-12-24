# Make what we have good: the improvement plan (24 Dec 2026)

**Your ask:** improve the functionality Trace already has, rather than add features.
**Status (24 Dec):** step 1 is built (decisions 800–804 and 820–825): you said yes to its last five fixes and the
free-space check. Step 2 is approved and mostly done (826–829): "Trace test" is on the phone, and the fast build opens in a third of the
time. Trace dev hasn't changed yet; that waits for your yes. Steps 3–8 are a plan. If you agree, it goes ahead of the new features in `roadmap-100x.md`; the measured
dead ends listed there still stand.

## In short

Trace has grown faster than it has been tested: about 44,000 lines of app code and 18 screens in 20 days. Most of the
bugs you reported came from screens, speed and timing, which the PC tests can't see. Tonight's example: Ask had only
been scored on the PC, and on your phone it garbled numbers in long answers (step 5). Four things hold Trace back:

1. **Your work can quietly disappear.** Reading the code turned up 9 ways to lose a tick, a recording, a transcript or
   typed text. Most need bad luck. One of them (ticks undone in notes) can happen on a normal day. All are fixed in
   code now (step 1).
2. **The app you use every day is the slow, experimental build,** and new versions get tried out on it: 11 installs
   in 71 minutes on the night of 22 Dec, one of which crashed it.
3. **Finding things stops one step short.** Search and Ask find the right 40-minute conversation, then open it at the
   top.
4. **Too much lands on you:** 53 phone checks and 395 transcript lines are waiting, and most settings are somewhere in
   a 17-item menu.

**My recommendation:** no new features until steps 1–5 are done.

## The plan

| # | Step | What you'd notice | Size |
|---|---|---|---|
| 1 | Nothing you make can quietly disappear | Ticks stay ticked; a failed "Transcribe again" keeps your lines | 10 small fixes, built |
| 2 | A fast daily app that is tested before it reaches you | Quicker opening and scrolling; far fewer "please check this" notes | medium |
| 3 | Evening Requests: sorted before you look | The list is ready at 21:00; a request becomes a task in one tap | small |
| 4 | Search and Ask land on the exact line | A result opens where the words are; Back returns to where you were | large |
| 5 | Ask: no dead ends, less waiting | General questions get a next step; coming back to Ask is instant | small fixes |
| 6 | Conversations: less waiting, far less correcting | Real progress, nothing starts over, a short stretch instead of every line | medium |
| 7 | One Settings screen, shorter menus | The ⋮ menu goes from 17 items to about 6 | medium |
| 8 | Test the microphone settings, then upgrade the real Trace | Possibly better transcripts; one app for real use | small, then your OK |

The order is by how much you'd gain for the work. Steps 1 and 2 touch different files, so they can run at the same
time. 4 comes before 5, because "open the source" depends on it. 3, 6 and 7 don't depend on the others.

**How long:** this week's chats mostly took 10–90 minutes each from start to commit, and this is roughly 8–10 of them.
Time with the phone and your feedback will set the pace, not the coding.

---

### 1. Nothing you make can quietly disappear

Nine ways to lose something, and the crash of 22 Dec. I confirmed all ten by reading the code. The lead chat tried the
first one on the phone, and it happens; the others haven't been tried there.

**Built on 24 Dec:** the first five by the lead chat (decisions 800–804), the other five and the free-space check in
the third row after your yes (820–825). The table's left side says how it was before.

| What happens today | The fix |
|---|---|
| You tick a task in the widget, from its reminder, or in Tasks, while its note is still open in Trace. Leaving the note unticks the box again. | The note screen saves only what you typed, and picks up changes made elsewhere |
| "Transcribe again" fails, for example because the recording is missing. Every line of that conversation is deleted, and with it who you said was speaking. The words you typed survive in a separate history, but you'd have to put them back one by one. | The old lines stay until the new transcript is complete |
| The phone's storage is full when a recording ends. No note is made, and a later start of Trace deletes the audio. | The recording is kept and gets its note at the next start; Trace checks free space before recording |
| You empty a voice note's text. The note and its recording are deleted (Undo for 10 seconds). | A note with a recording stays, as notes with an image already do |
| You press the bin while editing, then Undo. What you had just typed is gone. | Undo brings back the typed text too |
| Saving fails. Trace crashes, and the box you typed in is already empty. | The box is cleared only after the save worked |
| The notes database gets damaged (rare). Android's library deletes it, Trace then deletes every recording and image as "unused", and after 7 nights the good backups have been replaced. | The damaged file is kept, all clean-up stops, and Trace tells you |
| The night digest rewrites today's digest. Lines you added to it are gone. | Your own lines are kept |
| One tap on ✕ throws away up to 10 minutes of a voice note. | Undo, as with notes |
| An older build is installed over a newer database. Trace crashes at every start (22 Dec, 23:08). No notes were lost. | Each database version gets its own build number, so Android refuses the older build |

- **Why first:** these are the cheapest fixes with the worst consequences. An app that is meant to remember for you
  can't lose things.
- **Done when:** each one has a test that fails today and passes afterwards.

### 2. A fast daily app that is tested before it reaches you

**Why it's slow.** "Trace dev" is a debug build. It's like running a website from `npm run dev` instead of the
production build. Android doesn't prepare its code in advance, so the phone compiles it while you use it. The phone
confirms this: Trace dev is listed as "run-from-apk", while the real Trace is "speed-profile" (the most-used code is
prepared). Android's own guide warns that debug builds cost screens like ours a lot of speed
([source](https://developer.android.com/develop/ui/compose/performance)). The freeze on 20 Dec had its own cause, now
fixed, but its trace was full of code compiled this way.

**What to do, in this order:**
1. **A separate test app, "Trace test".**
   - It has the production settings, invented notes (we already have a set of 59), no app lock, and screenshots allowed.
     The "two apps on the phone" rule in CLAUDE.md gets a line for it.
   - I install and break things there over USB, not in your app. This also proves the production build: none made
     after 5 Dec has ever run on the phone.
   - I went through the 53 waiting phone checks: about 45 are "tap this, see that", which I can do there myself. The
     rest need your real messages or a night to pass.
2. **Measure.** The same screens in both builds: opening Trace, scrolling home, a 345-line conversation. I haven't
   measured the difference yet.
3. **If opening or scrolling gets at least 30 % better, make Trace dev a production-style build.** It keeps its name,
   its notes and its models. It installs as a normal update and can be switched back.
4. **One install script,** used by one chat, at most once a day. It pulls your answers, backs up the notes, refuses an
   older database version, installs, opens Trace and checks for a crash. Today this is done by hand from written rules.

**Fast Trace dev, or move to the real Trace now?**

| | A. Make Trace dev fast (my pick) | B. Move to the real Trace now |
|---|---|---|
| Your effort | none | backup, restore, 3 GB of models, permissions and app lock again |
| Risk | can be undone | the production build is still unproven on your phone |
| Notes to me ("note for Claude", ratings) | keep working | would have to be rebuilt |
| Work for me | the PC scripts need a new way to read the notes (today's works only on debug builds) | the same |
| Tidiness | your real notes stay in an app called "dev" | cleanest in the long run |

A first, B in step 8, once the fast build has gone two weeks without a crash.

**Test app, or a phone emulator on the PC?** The test app. An emulator would need a big download, and this PC had
0.6 GB of its 15.6 GB of memory free tonight with the other chats running. It also has no real microphone, and its
speed says nothing about your phone. Later I'd add automatic screen tests on the PC for about 8 key paths; that is a
240 MB download, so I'd ask first.

**Measured on 24 Dec** (Trace test, made-up notes, two runs per build; details in decision 829):

| | Slow build (today) | Fast build |
|---|---|---|
| Opening Trace | 0.56 s | 0.18 s |
| Late frames, scrolling home | 4.6 % | 0.2 % |
| Late frames, scrolling the 345-line conversation | 2.7 % | 0.1 % |

**Checked on Trace test:** `scripts/trace-test.py check` opens 7 menu screens, People, Tasks and the long conversation, and
writes, undoes, redoes, finds, deletes and brings back a note. All fine on the fast build, no crash. It doesn't cover
Ask, Chat, recording, OCR, widgets or notifications, so most of the 53 checks are still open.

- **Done when:** at most 8 checks are left for you, and the before/after speed numbers are in this file.

### 3. Evening Requests: sorted before you look

You went through this list on each of the last three evenings (21, 22 and 23 Dec), soon after the 21:00 reminder.
Nothing else in Trace gets used that regularly.

- **Sort before the reminder.** The AI filter runs only while the phone is charging and idle, so at 21:00 the day's
  messages are usually still under "Not sorted yet". You switched the filter on at 21:08 on 23 Dec; at 23:22, 9
  messages were still unsorted. Run it just before the reminder if the battery is above about 30 %. At 1.5 to 2.3 s a
  message (an estimate), 60 messages take 1½ to 2½ minutes.
  - *Battery:* you asked for low battery use, so today it waits for the charger (Decision 687). But Trace used only
    about 16 mAh in 22 hours off the charger on 23 Dec, so there is room for this.
- **Make a task, not just a note.** A request offers "Save as note"; Tasks didn't exist when Requests was built. Add
  "Make task" with a date.
- **Fewer buttons that teach more.** There are four today (Save as note, Done, Dismiss, Not for me), and only "Not for
  me" teaches the filter. Go down to three: Make task, Done, Not for me, each with Undo.
- **Then measure on your own answers.** Of the last 10 requests, you dismissed 8 and marked 2 done. "Dismiss" may just
  mean "seen", so this isn't proof of bad picks. With the new buttons, your taps will tell.
- **Done when:** the list is sorted when the reminder arrives, and at least half of "For you" gets a task or a Done.

### 4. Search and Ask land on the exact line

Three of my four code checks found this independently. It would do the most for trust: a wrong answer with a source
looks right until you can see the line behind it.

- **A search result, an Ask source or a timeline entry opens at the matching line, highlighted.** Today only the
  conversation's number is passed along, so it opens at the top, and a transcript can be 345 lines long.
- **Find inside a conversation,** with next and previous. There is none today.
- **Every Ask source can be opened,** to edit, tick or play it. Today only conversations can; a note opens as a pop-up
  you can only close.
- **Back returns to where you were.** Opening a note from Tasks, Timeline or a person's page closes that page, and Back
  lands on home. This is the big part of the step: the note page lives inside the home screen and has to become a
  screen of its own.
- **Also:** a note opened from search can close by itself when an edit removes the searched word.
- **Done when:** from any result, the words you looked for are on screen without scrolling, and Back returns to the
  results.

### 5. Ask: no dead ends, less waiting

**The answers themselves** are being worked on tonight in two other chats:

- *Ask: fix the misses on real questions* improves what Gemma gets to read. 29 of your 45 real questions are right
  today, but that was only measured on the PC.
- The lead chat found that your phone does worse. Its graphics chip calculates in half precision, and that garbles
  numbers in long prompts ("Rs 6,8,5000" for 6,850). Of 30 made-up long questions on your phone, 17 got an answer with
  a number that was nowhere in the notes. In full precision, none did (Decision 805). *The price:* a typical long
  answer takes about 12 s instead of 8. I think that's worth it: a wrong amount is worse than a slow one.

Two things are left to do about the answers:

- **Score Ask on the phone, not only on the PC.** The same 45 questions would take about 10 minutes there.
- **Write old conversation summaries again, once.** They were made in half precision too, and Ask uses them as a
  source. Its number check can't catch this, because it compares the answer with the same summary.

The rest of this step is about everything around the answer:

- **A general question gets a next step.** "What's the capital of India?" ends at "I couldn't find that in your
  notes". Add a button, "Ask Gemma without your notes", that carries the question over. Chat already links to Ask, but
  not the other way round.
- **Coming back is instant.** Gemma is unloaded the moment you leave Ask, so opening a source and coming back costs
  3–5 s today; in full precision I don't know yet. Keep it loaded for one minute, but only while you're still in
  Trace.
  - *The cost:* about 3 GB of the phone's 12 GB of memory for that minute. It would still unload at once when a
    recording starts.
- **The screen stays on while Gemma loads or writes.** The phone switches its screen off after 60 seconds, and that
  cancels the answer. The very first load in full precision takes about 2 minutes.
- **Search shows word matches at once.** The first search after a pause waits about 1.8 s for the meaning model, and
  nothing says so.
- **It says what it's waiting for,** for example a conversation summary that is still being written.
- **"What reminders do I have?" reads your reminders.** Today it can't see them.
- **Answers can be copied,** as in Chat.
- **For one long conversation, it says how much it read.** Gemma reads about 2,400 of the 15,000–20,000 tokens (word
  pieces) in a 40-minute talk, but the answer says "I couldn't find that in this note".
- **Last: short follow-ups** ("and tomorrow?"). A cheap way was chosen on 16 Dec (Decision 497) and never built.
- **Done when:** each point passes in the test app and none of the 45 questions gets worse, on the phone too.

### 6. Conversations: less waiting, far less correcting

**Stop correcting every line.** The 395 lines left in the two new conversations would take you 6–8 hours: 6 going by
minutes of audio (8.5 minutes of work each), 8 going by your 73 seconds a line. In the stretch you checked fully, 30 of
38 lines needed a fix. Faster buttons would save perhaps 10 seconds a line (my guess); the rest is listening and typing.

- **What I'd ask instead:** one stretch of about 5 minutes in each of the two, at most 1½ hours in all, and only if you
  want to. That's what the measuring needs: nearly all of today's evidence comes from one car
  recording. Training the model on your corrections needs about 2 hours of corrected audio. You have 19 minutes, and
  the rest is about 14 more hours of work, so I wouldn't plan on it.
- **Make that stretch quick.**
  - It opens where you stopped, plays the line by itself, and repeats it on a tap.
  - "This line is right" and "Save & next" move on, and it shows "checked to 4:10".
  - The keyboard stops auto-correcting Hindi words typed in English letters. (My guess is that it does this to you.
    Tell me if it doesn't.)
- **Remember the script.** Every Hindi conversation opens in Devanagari, even if you always switch to Roman.
- **Show real progress.** The bar moves once per 10 minutes of audio, so a shorter recording shows 0 % until it's done.
- **Never start over.** A new recording, an install or a restart throws away the transcription so far. Save each
  finished 10-minute part.
- **Say when it's ready, and when it went wrong.** A recording that fails is only written to a log. A phone call may
  record as silence; that needs a test.
- **Voice notes learn from your fixes too,** and get "Transcribe again". Today they have neither, and in the one test
  we did, about 1 word in 4 was wrong.
- **Unsure words:** I run the waiting test in the test app instead of asking you, then switch it on if it passes.
- **Done when:** an interrupted transcription continues, and your time per line, which Trace already records, is lower
  than today's 73 seconds.

### 7. One Settings screen, shorter menus

- **The ⋮ menu has 17 items in one flat list,** and there is no Settings screen. Three past decisions (324, 584, 707)
  already point to one.
  - *Move into Settings:* models, app lock, the three backup items, colours, automatic screenshots, morning and digest,
    Requests, My fixes, answer ratings, error log, your voice sample.
  - *Leave in ⋮:* record a conversation, timeline, requests, import images, chat, Settings.
- **One name per thing.** "Conversation", "Conversation mode" and "Record conversation" are the same thing today. So
  are "Requests to review", "Requests from messages" and "Evening review".
- **Show which notes have a reminder.** Nothing on the home cards says so, and tapping the ⏰ on a note cancels the
  reminder at once, with no Undo. It should offer change or remove.
- **One place to turn notifications on and off.** Trace has six kinds.
- **Done when:** ⋮ has at most 7 items, and every setting is at most 3 taps from home.

### 8. Test the microphone settings, then upgrade the real Trace

- **Microphone test.** About 1 word in 4 is wrong in family conversations, and every speech-model idea measured so far
  did worse or no better. Tonight's test shows how little is left in guessing words better: a version that had already
  read your corrected text still got 21.6 % of the words wrong, against 26.9 % today. Better sound is the cheap thing
  left to try.
  - Trace has only ever recorded with one of Android's microphone settings. I can play labelled clips from a laptop
    speaker and record them with each setting in the test app. After that comes phone placement, with you.
  - This may find nothing.
- **The real Trace.** Once Trace dev has gone two weeks without a crash, move your notes into the real app. That needs
  your OK on the day.

## What I'd hold or stop

- **New features until step 5 is done.** That includes tonight's memory profile. It is finished on a branch and off by
  default. It narrowly met its bar on invented notes, but found nothing to propose in your 16 current typed notes, and
  it adds an 18th menu item and a database change. I'd leave it unmerged until you have more notes.
- **Correcting all 395 lines** (step 6).
- **More model hunting.** For transcripts, these are measured dead ends: other speech models, noise removal, loudness,
  different cutting, Gemma clean-up, and favouring your own words. For Ask, so is the bigger Gemma. Both Gemma tests
  ran on the PC, so the half-precision problem doesn't change them.
- **The 486 decisions marked "review".** Treat them as accepted. I'd bring one back only when your use shows it was
  wrong. Nobody should have to read 486 of them.
- **Polishing what is too new to judge:** timeline, tasks and the morning card are 1–2 days old. Use them for two weeks
  first.

## How we'll know it worked

| | Today | Goal |
|---|---|---|
| Known ways to lose your work | 9 (5 being fixed) | 0, each with a test |
| Days in a row without a crash or freeze | 1 (last crash 22 Dec) | 14 |
| Phone checks waiting for you | 53 | 8 or fewer |
| Requests you act on | 2 of the last 10 | at least half |
| A search or Ask result opens at | the top | the line |
| Long answers with a number that's nowhere in the notes (30 made-up questions, on the phone) | 17 | 0 |
| Coming back to Ask within a minute | 3–5 s | no wait |
| Correcting asked of you | 395 lines, 6–8 hours | two 5-minute stretches, at most 1½ hours |
| Items in the ⋮ menu | 17 | 7 or fewer |
| **Things you save in a week** | **about 7** | **going up** |

The last row is the real test. The others only matter if they make you use Trace more.

## What I need from you

1. A yes to this order, or what you'd change.
2. An OK for a third app on the phone, "Trace test". It takes about 100 MB, plus up to 3 GB for models while testing;
   the phone has 35 GB free.
3. The phone plugged in and unlocked on some evenings, so I can run the checks.
4. Still open from before, and worth doing this week: copy the release key and the project to a USB drive (items 10 and
   31 in MY-TASKS.md). No code change can replace those.

## How sure I am

- **Checked twice in the code:** the ten problems in step 1, and those named in steps 3–7. A code check found each
  one and I re-read the code, except where the appendix says otherwise. Only the unticked box has been tried on the
  phone. Three of the ten (storage full, a failed save, a damaged database) also need something to go wrong first, and
  I haven't seen that happen.
- **Not measured:** how much faster a production build is on your phone; how much the new correcting flow saves.
- **Measured on the PC only:** 29 of 45 right for Ask. Your phone probably did worse.
- **Measured by the lead chat, not by me:** the 17 of 30. I read its write-up and the change, and they agree.
- **Estimates:** 1.8 s for the first search, 1½ to 2½ minutes to sort 60 messages, all the correcting times.
- **Small numbers:** 10 requests are too few for a percentage.
- **Your data:** I counted notes, taps and corrections. I didn't read your notes, apart from the ones you wrote to me.

---

## Appendix: the problems, with their place in the code

For whoever builds this. Use decision numbers from 820; 800–819 belong to the lead chat. Line numbers are those of
main at 1ab34e5, before the lead chat's fixes. Paths are under `app/src/main/kotlin/app/trace/android/`, unless they
start with `ai:` (`ai/src/main/kotlin/app/trace/ai/`) or `speech:` (`speech/src/main/kotlin/app/trace/speech/`).
Sizes: S = small, M = medium, L = large. "(not re-read)" = only the code check saw it.

**Losing work (step 1).** 1–10 are fixed (decisions 800–804, 820–825); 11 and 12 are open.

| | Problem | Where | Size |
|---|---|---|---|
| 1 | Open note saves its old text over a tick made elsewhere; breaks Decision 663. Test it too with text typed, Home, and a tick on the widget within 5 s: leaving saves the text, so the note screen's starting text must move along | `ui/NoteEditorScreen.kt:134,191,198`, `tasks/Tasks.kt:97-105`, `data/NoteRepository.kt:141` | S–M |
| 2 | Failed "Transcribe again" stores an empty list of lines, and so does a second run that hears nothing. `correction_events` keeps the typed words; `correctedSpeaker` is only on the lines | `conversation/Conversations.kt:340,345-348`, `data/ConversationDao.kt:51-56` | S |
| 3 | `.part` renamed before the note is inserted; the start-up clean-up then deletes it | `conversation/Conversations.kt:233-255`, `voice/VoiceNotes.kt:45-75` | S |
| 4 | Emptying the text deletes a note that has audio | `data/NoteRepository.kt:154` | S |
| 5 | Delete while editing doesn't pass on the draft | `ui/NoteEditorScreen.kt:244`, `ui/NotesScreen.kt:289-291` | S |
| 6 | Box cleared before the insert; no error handling on saves; start-up recovery the same (last one not re-read) | `ui/NotesScreen.kt:631-634`, `ui/NotesViewModel.kt:227-252`, `capture/LockScreenNoteActivity.kt:106`, `TraceApplication.kt:160` | S |
| 7 | No corruption handler, so the library's default deletes trace.db; clean-up and backup pruning carry on | `data/TraceDatabase.kt:101-104`, `voice/VoiceNotes.kt:69-73`, `screenshots/ImageStore.kt:102-109`, `backup/AutoBackup.kt:307-328` | S–M |
| 8 | Digest rewrite replaces the whole note | `digest/Digests.kt:99-102` | S |
| 9 | ✕ deletes the recording at once | `voice/VoiceCapture.kt:166`, `voice/VoiceViewModel.kt:98-99` | S |
| 10 | `versionCode` is always 1 | `app/build.gradle.kts:34` | S |
| 11 | `@Transaction` sits on `setCorrectedSpeaker`; `updateLines` has none. Leaving right after Save can skip the learning (second part not re-read) | `data/Corrections.kt:145,175`, `conversation/ConversationActivity.kt:552` | S |
| 12 | Text typed into an open note is lost if Trace crashes or is force-closed before you leave the note (leaving the note or the app saves it; Home's quick box is safe). Seen on Trace test, 24 Dec | `ui/NoteEditorScreen.kt:242` | S |

**Requests (step 3)**

| Problem | Where | Size |
|---|---|---|
| The reminder counts only what the rules caught and never sorts first | `watcher/EveningReview.kt` (`doWork`), `watcher/AiFilter.kt` (`schedule`) | S |
| Four buttons, no task, no Undo | `watcher/ReviewActivity.kt:384-388` | S |

**Finding things (step 4)**

| Problem | Where | Size |
|---|---|---|
| `openConversation` carries only the note's id | `conversation/ConversationActivity.kt:139`; callers `ui/NotesScreen.kt:325`, `ask/AskActivity.kt:147`, `timeline/TimelineActivity.kt:122` | M |
| The source pop-up starts at the top; only conversations can be opened; image, title and summary text missing | `ask/AskParts.kt:587-612` | S–M |
| A task found by search opens the Tasks screen, not the task | `ui/TaskResults.kt:37` | S |
| Opening a note from elsewhere clears the screens above home | `reminders/Reminders.kt:183-187`; used by `tasks/TasksActivity.kt:135`, `timeline/TimelineActivity.kt:125`, `people/PeopleActivity.kt:208` | M–L |
| The open note is looked up in the search results, so it can vanish | `ui/NotesScreen.kt:190-191` | S |

**Ask and search (step 5)**

| Problem | Where | Size |
|---|---|---|
| "Couldn't find" offers nothing next; `openChat` can't carry a question | `ask/AskViewModel.kt:442-446`, `ask/AskParts.kt:257-282`, `chat/ChatActivity.kt:73` | S |
| Leaving the screen cancels the answer and unloads Gemma; nothing keeps the display on | `ask/AskActivity.kt:162-166`, `ask/AskViewModel.kt:220-229`, `ai/AiServices.kt:104-107` | S–M |
| Word matches wait for the meaning model | `ui/NotesViewModel.kt:172`, `ai/HybridSearch.kt:56-65` | S |
| Ask waits for a running summary while saying "Reading 6 notes…"; summaries have no length cap | `ai:LlmEngine.kt:146-148`, `ask/AskTurns.kt:129-136`, `ai/GemmaSummarizer.kt:33` | S |
| Old summaries, written in half precision, are a source for Ask, and the number check compares with the same text. `redoSummary` can write them again; summaries can't be edited by hand. Leave digests: a rewrite replaces lines you added | `ai:ask/AskRetrieval.kt:160-174`, `ask/AskViewModel.kt:479-483`, `conversation/Conversations.kt:434` | S |
| "Reminder" with no other word finds nothing; reminders set on notes are never passed | `ai:ask/TaskSources.kt:51-52`, `ai:ask/TaskLists.kt:175`, `ask/AskViewModel.kt:677` | S |
| "Answers come from this note only" is shown for several notes | `ask/AskParts.kt:117` | S |
| If the meaning model fails, Ask fails, while search falls back to words | `ask/AskViewModel.kt:588` | S |
| After one failed load, the red error stays and "Try again" does nothing | `ask/AskViewModel.kt:201-202` | S |

**Conversations and voice notes (step 6)**

| Problem | Where | Size |
|---|---|---|
| A new recording cancels a transcription; results stay in memory until the end | `conversation/ConversationService.kt:112-115`, `speech:ConversationTranscriber.kt:80-143` | M |
| Progress once per 10-minute window | `speech:ConversationTranscriber.kt:142,247` | S |
| No "ready" notice; a failed recording is only logged | `conversation/ConversationService.kt:135-144,234-239` | S |
| Silence during a phone call isn't noticed (needs a test) | `voice/VoiceRecorder.kt:66-73` | S |
| Roman isn't remembered | `conversation/ConversationActivity.kt:171` | S |
| Saving a right line records nothing; no place to resume. The correction history can probably hold "checked", so no database change | `conversation/Conversations.kt:577`, `conversation/ConversationActivity.kt:228` | M |
| The fix list is applied on the main thread, so the page may stutter on opening and after Save | `conversation/Conversations.kt:883-888` | S |
| Voice notes don't use the fix list and have no "Transcribe again" | `voice/TranscriptionQueue.kt:98-110` | S–M |
| After a failed summary the page still says one "will be written"; "Redo summary" deletes the old one first | `conversation/ConversationActivity.kt:1038-1042`, `conversation/Conversations.kt:434-439` | S |
| With the microphone refused, Start does nothing and says nothing | `conversation/ConversationModeActivity.kt:104-108` | S |
| Deleting a conversation from its own page can't be undone; from home it can | `conversation/ConversationActivity.kt:628` | S |

**Menus and home (step 7)**

| Problem | Where | Size |
|---|---|---|
| 17 flat items, no Settings screen | `ui/NotesScreen.kt:363-375,955-989` | M |
| No reminder mark on cards (not re-read); the ⏰ chip cancels at once | `ui/NoteCards.kt`, `reminders/ReminderUi.kt:199-202` | S |
| "Remind me" makes a #todo note, "Make task" beside it a task | `reminders/SuggestedRemindersUi.kt:66-77` | S |
| A half-edited task is lost on rotation or the app lock | `tasks/TasksActivity.kt:137` | S |
| Timeline and Requests settings use 21:05, everything else 9:05 pm | `timeline/Timeline.kt:105`, `watcher/WatcherSettingsActivity.kt:192` | S |
| Home reloads every note with its full transcript on each change. Fine at 33 notes, worth timing at 1,000 | `data/NoteDao.kt:31`, `ui/NotesScreen.kt:498-522` | M |
