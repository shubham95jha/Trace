# Phone checks for the holiday work

What was built in the holiday and has never run on a phone. Read `docs/PHONE.md` first. **Only in Trace test**, never first
in Trace dev; `mCallState` must be 0 before any tap. Tick a line when it passed, and delete the file when all are done.

**Needed in Trace test:** the models (`python scripts/trace-test.py models`), a conversation of 100+ lines, a typed note of 3+
screens, a voice note, a note with an image that has text in it, two open tasks (one made from a note).

## 1. First of all
- [ ] Transcribe one recording of 2–5 minutes. The percentage climbs steadily and the transcript appears. The progress
  display uses a native call that has never run on a phone (Decision 862); if this crashes, stop and install nothing.
- [ ] `python scripts/trace-test.py check`. Its "Edit note" step now opens the new note screen.

## 2. Transcribing never starts over (Decisions 860–866)
- [ ] Import 25 minutes or more, wait until it's past 50 %, force-stop Trace test and open it again. It goes on from about
  40 % or higher, not from 0 %.
- [ ] During a transcription, record for 1 minute, then stop. The recording's notification keeps its Stop button. The first
  transcription goes on, then the new one starts.
- [ ] The same with a 6-minute recording. Both transcripts arrive.
- [ ] Lock the phone before a transcription ends. The notice shows only date and length; tapping it opens that conversation
  after unlocking.
- [ ] "Redo summary": the old summary stays until the new one is there.
- [ ] Refuse the microphone twice, then tap Start recording. A message appears, and "Open settings" opens Trace's page.
- [ ] Correct a word in a conversation with "Always fix this", then say that word in a voice note. The note has the
  corrected word.

## 3. Search and Ask open at the exact line (Decisions 850–855)
- [ ] **Saving:** in a typed note, type " test", wait 2 seconds, force-stop, open again. " test" is there.
- [ ] **Search:** search a word far down in the long conversation, scroll down the results, tap that one. The line is on
  screen and outlined, the word marked. Back shows the same results at the same place. Again with the long typed note.
- [ ] **Image:** search a word that is only in the image's text. The note opens with that text unfolded and on screen.
- [ ] **Find:** magnifying glass in the conversation, a word with several hits. The arrows give "2 of N"; Back closes it.
- [ ] **Searched note:** open a result, delete the searched word, wait 2 seconds. The note stays open.
- [ ] **Task:** search a task's word and tap it. Tasks opens with that row tinted; Back returns to the search.
- [ ] **Back:** from Tasks, Timeline, a person's page and a related note: scroll down, open a note, go back. Same screen,
  same place.
- [ ] **Ask:** tap a source, then the [1]. The note opens at that line and can be edited; Back shows the answer. Again while
  the answer is being written: after Back it has gone on, not "stopped". Then stay in the note and check with `dumpsys
  meminfo` that Gemma's memory is freed after about a minute.
- [ ] **Bin:** delete a note opened from Tasks, and one opened from Ask. "Note deleted · Undo" shows there, and Undo works.
- [ ] **Rotation and lock:** rotate while editing: text, editing and place stay. With app lock on, come back after the lock
  time: the lock, then the same note. A screenshot of an open note is black or refused.
- [ ] **From outside:** with a note half edited, tap the widget's note, the "New note" tile and a reminder. Each opens its own
  thing, and the edit is saved.

## 4. Evening Requests (Decisions 840–844)
Nobody has tried these commands yet. **Switch WhatsApp and Messages off first** in Requests → Settings, so that no real message
gets in. Then turn the watcher on, give notification access and turn on the AI filter.
- [ ] Post a message; "Shell" then appears under Apps in Settings, allow it. Then 5 or 6 more with new tags (t2, t3 …), with
  chatter ("nice photo") and one without a day ("send me the photos"):
  `adb shell "cmd notification post -S messaging --conversation Rohit --message 'Rohit:kal call karna' t1 x"`
- [ ] **Sorting on battery:** `adb shell dumpsys battery unplug`, `adb shell dumpsys battery set level 60`, reminder 3 minutes
  ahead, leave the app. "N requests to review" without "not sorted yet"; logcat (`TraceWatcher`) says "Before the
  reminder: SORTED". Note how late it came and how long sorting took.
- [ ] **Low battery:** new messages, level 20, reminder 3 minutes ahead. The reminder counts the unsorted ones, the log says
  BUSY. **Then `adb shell dumpsys battery reset`.**
- [ ] **Make task** on "kal call karna": "Task made", with Tomorrow selected. Tap Today, look in Tasks. Undo: the request is
  back and the task is gone.
- [ ] **Done, then Not for me,** on two requests. Both lines stay with Undo; undo the first one last.
- [ ] **Filter off, then Not for me:** the request goes, and Undo brings it back.
- [ ] The three buttons fit on one line at the user's font size.
