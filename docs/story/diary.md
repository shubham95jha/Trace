# Diary: what we did, when and why

For you, to read when you have time. Newest day first. Each day says what was done, why this way and not another, what went
wrong, and how we got around it. How it all began is told in the chapters next to this file, which are being written.
Decision numbers point to `docs/DECISIONS.md`. Nothing from your notes or recordings is in here.

## Fri 25 Dec 2026, night

**In one line:** three improvements merged, Ask and the chat improved, and a new order of work: transcription first.

### What we did
- **A holiday plan.** Usage counts half until 4 Jan, so we planned nine pieces of work, and you said yes. Three were built
  in parallel, each by its own chat: evening Requests sorted before you look (840–844), search results that open at the
  exact line (850–855), and transcribing that goes on where it stopped (860–866).
- **Checked together:** all 1,166 automatic tests pass with the three merged.
- **First try on the phone,** in Trace test, the copy with made-up notes: a 3½-minute recording was transcribed without a
  crash. "Unsure words" also works: it underlined 48 of 347 words in one real conversation.
- **Ask without dead ends** (890–899). When your notes don't have the answer, one tap asks Gemma without them. Gemma stays
  ready for a minute, the screen stays on while it writes, search shows word matches at once, and answers can be copied.
- **Images in the chat with Gemma** (930–933): you missed the button there, so it was built the same night. Gemma gets the
  text the phone reads in the picture, and remembers it for the next questions.
- **The story so far:** nine chapters next to this file, written from the decisions and the history of the code.
- **You said yes to 26 GB of downloads** for the Hindi test and the training.
- **You set a new order:** transcription first, then the summaries, and less testing for you.

### Why this and not that
- **Trace test before Trace dev.** One new part calls the speech library in a way that had never run on a phone. A crash
  there costs nothing; in Trace dev it would hit your own work.
- **Chat images: read the text now, look at the photo later.** On made-up bills, Gemma got 27 of 27 questions right from the
  text and 23 of 27 from the picture, two to three times slower (373, 374). Photos without text were never tried, so they get
  a test first.
- **Public conversations instead of yet another speech model.** Five other models, two noise removers and a clean-up by Gemma
  all did worse than what we have. But nearly all of that was judged on one car recording of 15 minutes. A wider test tells
  us more than an eleventh idea.
- **A research collection instead of YouTube.** YouTube forbids downloading, and nobody has checked what is said in the
  videos. The collection (IndicVoices) has free talk and conversations recorded on phones, each with a transcript written by
  a person, and its licence allows this use.
- **Training our speech model, after saying "not now" on 16 Dec (508).** Two reasons against it are gone: there is audio to
  learn from, and its makers offer the trainable version without a login. We had missed that link.

### What went wrong, and how we got around it
- **The full check failed after 12 seconds, and we almost missed it.** The message said "completed", and the results of an
  older run still showed 0 failures. The cause was a damaged cache of the compiler, not our code. The lead chat cleared it
  and ran everything again. Lesson: look at the exit code, and check that the result files are new.
- **The faster build of Trace dev quietly skipped "unsure words".** To make an app small and fast, Android's build tool gives
  classes short new names. The feature first tests itself with a small sound clip, and looked for that clip next to its
  class, as `getResource` does in Java. With the new name it found nothing and switched itself off. Trace test showed it
  before Trace dev got that build. After the fix, all 347 words of a real conversation got a score.
- **Two chats asked you the same question, and both began the same installation.** Since then only one chat asks you about
  a thing, and only one chat at a time holds the phone.
- **Android closed Trace dev at 02:19.** The phone ran out of memory while Trace loaded Gemma in the background. Nothing was
  lost. Which job did it isn't known yet; the code review at the end of the plan looks for it. Until then, the new Ask
  code gives Gemma's memory back as soon as you leave Trace.
- **Ask gave a wrong amount, and we first blamed the wrong step.** It looked like a mistake of the summary. In fact it began in
  the transcript: a short reply with a second amount was misheard. The summary then gave the first amount to both things,
  and Ask repeated it. You had said that transcription has to be right first; this is the proof.
- **Android no longer warns an app about low memory while it's on screen** (since Android 14). So Trace now looks at the free
  memory itself, every 5 seconds, while Gemma waits unused.
- **Gemma took a name in a picture's text for a person in the picture.** It only gets the text and can't see anything. Code
  now recognises such questions and reminds Gemma of that.
- **My budget guess was far off:** 35–50 % of a week for the plan. After the first three pieces it looked more like 15 %.

### What we learned
- **Summaries were only ever tested on a made-up conversation,** never on a real one. That gap is now in the plan.
- **Our 45 test questions hide some transcript mistakes,** because they were written from the transcripts themselves.
- **The two copies of the app pay off:** the risky part was tried where nothing could be lost.

### Still open
- The microphone test needs a daytime hour, because it plays clips out loud.
- The Ask work and the chat images are tested on the PC only, not on a phone yet.
- Whether training really helps. The test with public conversations will tell.
