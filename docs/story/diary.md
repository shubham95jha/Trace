# Diary: what we did, when and why

For you, to read when you have time. Newest day first. Each day says what was done, why this way and not another, what went
wrong, and how we got around it. How it all began is told in the chapters next to this file, which are being written.
Decision numbers point to `docs/DECISIONS.md`. Nothing from your notes or recordings is in here.

## Fri 25 Dec 2026, morning

**In one line:** the 20 bug fixes are on your phone, the exam for the trained speech model turned out to lean towards the old one,
and the summaries get their first real test.

### What we did
- **The fixes of the bug hunt and the phone checks were merged** at 07:36. They go to Trace test first, then to Trace dev. A
  second round of the bug hunt has begun.
- **The small gain from the training is real** (948). Compared speaker by speaker, the trained model makes 0.8 points fewer
  mistakes in conversations at a table. That is more than chance, but far from enough.
- **A test for summaries.** So far they were only measured on one made-up conversation. In the training pack we found 256 phone
  calls with both sides, written down by people. 36 of them are set aside for the test. For each one, two readers (Claude
  agents) wrote down what a good summary has to say, before anyone had seen a summary and without knowing each other's list.
  91 % of what one wrote, the other wrote too, so the answer key holds. Its limit: nearly everything in these calls is said
  outright. What people mean between the lines has to be tested on your own conversations.
- **The phone went through a whole round of checks by itself, without a crash,** in Trace test. After that, Trace dev got the
  same version at 09:28. All your notes and corrections are there.
- **The bug hunt's second round** (922–926): all six suspected bugs were real, four proven by a test, two worked out from the code.
  Also fixed: a possible crash with very long notes, a screen that froze when you cancelled enrolling your voice, and an Undo
  that took back newer work.
- **Prices on a photographed bill** (970). The phone checks asked about a bill photographed slightly askew, and Trace said the
  flour cost 65 instead of 380. It had read every number right, but put each one next to the wrong item. Fixed the same
  morning; it still has to be proven on the phone.
- **What Trace writes for a whole call.** Until now we had tested short pieces of speech. An agent put the 36 calls through all of
  the app's steps on the PC. With clear sound 32 % of the words are wrong, and 92 % stand under the right speaker. With echo and
  noise, as from a phone on a table, it's 56 % and 81 %. That is worse than the short pieces suggested (23 and 40 %). Part of
  the reason is new to us: in 9 of the 36 noisy calls, the voice detector had thrown away more than a third of the words before
  the speech model heard them. No training can bring those back.
- **A more sensitive voice detector isn't the answer.** Together with hearing each speaker's stretch on its own it made 3 fewer mistakes
  per 100 words in the calls, but 5 to 6 more on your car recording. Being tested instead: hear a recording both ways and keep the words
  the model is more certain of.
- **Pause at 16:12.** You asked for all work to stop. The tests were stopped half done and can go on from there.

**26 Dec, night**
- **00:30, on again.** You said yes to the speech model file and the summaries chat with one tap.
- **You listened to the test calls and said they seem good.** So calls between people who were given a role and a topic stay our test for
  real talk. Until then only my own numbers spoke for them.
- **The long training runs tonight, on your word.** Its material is chosen by a rule written down before the result: the new pieces
  (two people in one sound, short replies, noises without words) are used if whole calls come out no worse than with the old ones and the
  model writes fewer words into pure noise. Otherwise the old pieces are used, with the noises added.
- **The rule had a hole, and I changed the check after seeing the result.** Whole calls came out slightly better with the new pieces, but the
  words in pure noise went up (217 to 310), so by its letter the rule said no. But 303 of those came from one single noise. I then
  measured 60 different noises: words in 17 of them with the new pieces, 31 with the old ones, 26 with today's model. So the new pieces
  were used. Lesson: a check needs many different examples, not many minutes of the same one.
- **Hearing twice.** One pass as today, one with a sensitive detector and every speaker's stretch by itself; where they differ, the words the
  model is surer of stay. On the 18 practice calls: 32.4 to 28.2 % wrong words as recorded, 59.4 to 55.3 % with echo and noise, 75 to 44
  words in pure noise. Your car recording looks about 2 points worse by your lines, but three other recognisers side with the new words.
  The version and what counts as a pass were written down before the last check, on 36 calls nobody had measured. It passed: better on 35
  and 36 of them. Built the same night (Decision 974); not on your phone yet.
- **The second decoder is out** (Decision 954): fewer misheard words, but it skips more, and combining it with today's gained less than
  hearing twice.
- **The training crawled, and I blamed the wrong thing first.** At 03:07 it began, at 04:20 it was still at step 88 of 1,943. I suspected
  Gemma, which was using much of the memory. But alone it was no faster and used less than one processor core. The cause: it started a helper
  program for every short piece of sound, and on this PC that takes 1.5 seconds. Reading the files directly made it seven times faster.
  Lesson: measure where the time goes before asking others to wait.
- **How fast should the speech model learn?** (948, 953) Three speeds were tried, half an hour each. In conversations at a table
  the mistakes fell by 0.8, 1.2 and 2.0 points. The long training is ready to start.

**26 Dec, afternoon**
- **The long training is done, seven hours late:** the laptop kept going to standby from 05:28 to 13:44. Nothing was lost.
- **It learned what we wanted, but not enough of everything** (975). On whole calls with echo and noise 59.4 to 55.1 % wrong words, and it writes
  almost nothing into pure noise. As recorded only 32.4 to 31.5 %. The rule from before the run asked for 1.5 points in both, so it stays
  out of Trace for now, and the last test stays closed.
- **Nearly a false proof:** I wanted to try it on the 36 fresh calls of last night. They turned out to be in its own training material. A model
  that has heard the answers looks better than it is, so that test was dropped before it ran.
- **The summaries:** no new prompt helped the small Gemma. The large one with four extra rules got 72 instead of 58 points on six calls;
  the other twelve are running.
- **You allowed the trained model one last test** with a new rule, saved before it ran (976). It passed four of five parts: on public recordings
  with echo and noise 29.9 to 27.6 % wrong words, clean no worse. It failed on your own lines, 27.2 to 34.3 % (977). Much of that is
  probably the lines: they lack words that today's model skipped, and another recogniser hears 44 % of the "extra" words too. But a
  rule is a rule, so it stays out unless your ear says otherwise.
- **Summaries stay as they are** (957). The large Gemma with four extra rules got 74 instead of 58 points on 18 practice calls, but no fewer
  serious mistakes (17.5 against 14.5; the bar was half). Checking its own draft didn't help: it called nearly every sentence right.
  On six of your own conversations today's version gets only about 30 points. The test calls were too easy to show that.
- **You listened to 20 clips** without knowing which model wrote which text (978, 979): 9 for the trained model, 2 for today's, 9 undecided. A clear
  lean, but the rule asked for 12 clear answers and there were 11. You also noticed people talking at once. That was a good hint: nearly half
  of the trained model's "extra" words are there, because a corrected line holds only one person's words.
- **Background voices make both models invent words** (980). With a quieter second voice mixed underneath, today's model writes 34 extra
  words per 100 and the trained one 46, because its material taught it that every voice counts.
- **Three short trainings against that, and no night** (981). In two of them a stranger's voice lay underneath and its words were not to be written;
  the third had none, to compare. The best wrote 3 % fewer extra words; the rule, written before, asked for 20 %. So no long training
  follows. A longer one might do more, but these numbers don't promise it.
- **You chose the longer night all the same** (982). It takes the best of the three trainings to all 27 hours. What counts as a pass was
  written down before it started.

**27 Dec, early morning**
- **Hearing twice is in Trace dev** since 26 Dec, 22:23.
- **Summaries in the background don't get written yet** (964). The phone starts the job with Trace closed, but Gemma waits for 2.5 GB of free
  memory, and in three tries at night there were 2.2, 2.0 and 1.6 GB. A slightly lower limit wouldn't have been enough for the third.
- **So that job may now start with 1.9 GB** (958), but only while the phone is plugged in with its screen off. If Android closes Trace over it, the
  job is careful again for a week. Whether 1.9 GB is enough only the phone can show; it's tried in Trace test first.
- **You chose the summaries as the next job.** First the cause (959): in your real conversations about 74 % of the lost points are things that stood readable
  in the transcript and that Gemma left out, mostly in favour of something trivial. I had expected mishearing; it plays a part only in some
  of the wrong statements.
- **Three ideas against that, and none helped** (960): smaller parts, asking for tasks, amounts and outcomes, and showing an example. They make fewer wrong
  statements, but leave out even more: 23 to 29 points against today's 33. The small Gemma seems to understand too little of such a talk,
  however it is asked. So the summaries stay as they are.
- **The first night of the memory test gave no answer:** in 177 readings more than 1.9 GB was free only before 03:00, and the only try with the new
  limit came at 04:30. So when the job tries may matter as much as the limit. The second night starts in the evening.
- **Two smaller jobs, built side by side:** a Settings screen, so that ⋮ has 6 items instead of 17 (900-904), and correcting a conversation line by
  line, going on where you stopped (910-916). "This line is right" is kept in the correction history as a change that changed nothing, so the
  database stays as it is. Both go into Trace test together.

**27 Dec, day**
- **The background summary job ran** (958): on the phone, locked and charging, for 5 minutes, with about 2 GB free shortly before. Android left Trace alone. A
  before-and-after look at the summary itself is still to come, because there was an older one.
- **All three are in Trace dev** since 14:49: the Settings screen, correcting line by line and the lower memory limit. Every note, line and correction is
  still there.
- **The phone found three faults that no test and no reading had found.** Turning the phone closed every conversation page (916), the "Remind me"
  window lay behind its task after turning (904), and some speaker names were dark on dark (990, an older fault). All are fixed, and the
  phone script now looks for them. Two chats, this one included, had read the line that closed the page and seen nothing wrong. Lesson: a new screen
  isn't finished until it has been turned, locked and reopened on a phone.
- **The keyboard leaves "kal milte hain" alone** (913), which nobody could know beforehand.
- **A third bug hunt** went through the code added since 25 December and fixed nine faults (991). The worst: "This line is right" could lose its check mark, and
  the line its words, while the line before was still being learned. Others: a stopped summary could block all conversation work, and in 12 windows
  the last choices were cut off with the phone sideways. Two were proven by a test that failed before; most of the others come from
  reading the code, so they wait for a try on the phone.
- **Those fixes are in Trace dev since 20:15,** with two more that the phone turn led to: long lists jumped to the top when the phone was turned (992, a mere suspicion
  until then), and with a long line the Save button lay under the keyboard (993). Not tried on the phone: the check mark that got lost, and
  the microphone question.

**28 Dec**
- **Your idea: the AI should read the context before a fix changes a word,** and suggest a sentence where the transcript makes no sense. Your own example
  showed a real gap: today's rule looks only at the word before and after, and "bhaiya" stands before both the right and the wrong place. First a
  test on the PC against your corrections. The second idea failed on 7 Dec (at most 19 % of suggestions right, 167), so it
  is tried differently: only on unsure words.
- **29 Dec, night: both failed.** Gemma as judge of a fix broke 4 correct words where today's rule breaks 3 (994), and 4 of its 70 suggested
  changes were right (996). Why: it sees only the text, and the evidence is in the sound.
- **Next try: choices from the sound.** What else the speech model heard, up to three options under an unsure word, and the user taps. Such second opinions failed
  before because they had to replace the text by themselves; as an option, a wrong one costs only a glance.
- **You sent eight points** (29 Dec, 00:40): transcripts first, then Ask and summaries, pictures, the upgrade, better notifications, speakers by context, tasks from
  talks, images between paragraphs. They are rows 16 to 24 of the plan. Ask and notifications start tonight.
- **Choices from the sound failed too** (998): the right word was among the three at 28 % of the wrong places, and we wanted half. Tapping would even have cost more time than typing.
  The reason matters: at more than half of the wrong places the speech model never considered the right word at all.
- **What the test did find:** a fix learned on "laait" also changed "let". If a fix only fires on exactly the word it was learned on, 6 broken words become 1 and
  3 of 171 right fixes are lost (984). That gets built. Next question: can Gemma, which is on the phone anyway, hear the recording itself?
- **Which new speech model to try?** You left the choice to me. Tara has the best public numbers of those I could compare, but at 1.5 billion parameters it doesn't fit the phone. I chose
  Nemotron, taught by Zencastr on 15,000 hours of real Hindi conversations: small enough for the phone, and it learned not to skip short replies, which is
  one of our main faults. Its older sister lost against our model in December (509), so this is a real test, not a sure thing.
- **The night's training ran through and missed the first check** (983). It writes 9 % fewer extra words with a second voice underneath; 20 % was
  asked. Normal calls came out the same. It also skips more of the speaker's own words when somebody talks underneath. So the final test wasn't
  run, today's model stays, and training on this material ends.
- **What stays from all the training:** hearing twice, found along the way, helps the practice calls as much as the long training with noise and more with clear sound, and needs
  no new model.

### Why this and not that
- **A bill isn't just turned back by one angle.** That was the obvious repair. But hold the phone a little sideways, and the
  lines fan out: they climb at the top of the page and fall at the bottom. In 400 made-up photos of a long bill, every price
  was in the right row in 37 before the repair, in 198 with one angle, and in all 400 with what we built.
- **The long training doesn't use the fastest speed.** The fastest gained most, but by leaving out fewer words, while getting more
  of them wrong. With 14 times as many steps there is more time to do harm. So it takes the middle way.
- **Summaries still wait for free memory** (920). With Trace in the background, the phone had 1.5 to 2.2 GB free, and Trace wants
  2.5 GB before it loads Gemma. So the summary was written only when Trace was opened, 8 seconds later. We keep that for now:
  a late summary is better than an app that Android closes. First we measure how much is free on a normal day.
- **The bar for a trained model stays, although the exam leans** (949). Your 60 lines were made by correcting what today's model
  wrote. A mistake that was overlooked counts as right for today's model and as wrong for every other. Where the two models
  disagree, another recogniser hears the new words more often (32 %) than the old ones (15 %). So the trained model is
  probably a little better on your recording than its score says. Lowering the bar would have been the easy way out. Instead,
  this check now stands beside the score.
- **Ways of training are compared on strangers' speech only.** If we chose by your lines, they would stop being an exam.
- **Whole conversations for the summary test.** What somebody meant often only shows in the other one's answer.
- **The calls in that test stay out of the training,** with everything else their 42 speakers recorded. That costs 2.5 of 42.7
  hours.

### What went wrong, and how we got around it
- **Two heavy jobs started within two seconds of each other,** the full check and a training run. Both had looked at the free
  memory just before; together they left 56 MB. The training was stopped until the check was through. From now on a small
  script is the gate (`scripts/heavy.sh`): it waits for the memory and never lets two jobs start together.
- **We had overlooked what else is in the model file** that auto mode stopped during the night. It isn't only a cleaner start for
  the training. It also holds a second way of turning sound into words, which its makers call a bit more accurate. We had
  wanted to test that on 9 December (350) and couldn't get it without a login. It should be tried before the long
  training, because it may change what has to be trained.

- **The PC kept running short of memory, for a second reason.** A full check waited from 08:52 to 12:20 for its 4 GB and gave up.
  Smaller jobs had kept slipping in before it, so the gate is a real queue now. But the bigger reason was something idle: after
  each check, the build program stayed open for three hours with about 5 GB. It now ends after three minutes (971).
- **The answer key for the summaries was expensive.** Four agents read at the same time, and the 5-hour limit jumped to 60 %. For
  a list like that, two would have done. The next chats may use two at most.
- **The laptop's lid was closed from 10:33 to 12:24,** and all chats stood still. Nothing was lost. But tonight's training needs the
  lid open and the charger in.
- **Two chats used the phone at the same moment.** One had reported it free and then started one more check, while the other was
  installing. All tables of Trace dev's notes were compared with the copy made just before: identical.
- **Our test had heard very quiet sounds differently from the app** (951). That was found before the long training, which uses the
  same code. All results so far were worked out again; the gains became a little smaller.

### Still open
- The model file (0.5 GB) and the chat for the summaries each wait for one tap from you.
- The long training, about 8 hours in one night.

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
- **The phone now tests Trace by itself** (880–886): a script taps through Trace test and checks what appears, so that you don't
  have to. The hardest check passed: a 25-minute transcription was stopped by force at 53 %, went on from its last saved
  point at 39 %, and all 266 sentences were there.
- **A bug hunt** (920, 921): one chat read the code written since 22 December and fixed 20 bugs before you met them. The worst:
  - text you had typed could get lost when saving a note failed;
  - "Transcribe again" could put a person's name on somebody else's voice;
  - saving an open task could take back a tick you had made meanwhile;
  - with two lines that read the same, the wrong one could be ticked;
  - Ask cut off lists whose rows differ only in their numbers, like rides or bills.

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
  lost. The bug hunt found the job in Android's own record: a summary (920). Trace never asked first whether there was room.
  Now it only loads Gemma in the background when 2,500 MB are free, and otherwise writes the summary later. That number
  rests on two readings in one night, so it may still change.
- **The fast build couldn't read text in pictures** (808). The same build tool also throws out code that nobody seems to use.
  It threw out three parts of the text reader, because they are only started by name. Every test on the PC was green; the
  scripted checks on the phone found it. Trace dev had this bug from 00:14, when it got the fast build, until 05:44, when it
  got the fix. No picture was added to it in between, so nothing is missing. A new check on the PC raises the alarm if this
  happens again.
- **Many failures of the phone checks were the script's own.** Android's Settings page got stuck in front of Trace, and from
  5:00 the "Good morning" card covered the start of Home, which the script didn't expect. So every failure is looked at
  before it counts as a bug. That was worth it: the lost text in pictures first looked like one more mistake of the script.
- **Ask gave a wrong amount, and we first blamed the wrong step.** It looked like a mistake of the summary. In fact it began in
  the transcript: a short reply with a second amount was misheard. The summary then gave the first amount to both things,
  and Ask repeated it. You had said that transcription has to be right first; this is the proof.
- **Android no longer warns an app about low memory while it's on screen** (since Android 14). So Trace now looks at the free
  memory itself, every 5 seconds, while Gemma waits unused.
- **Gemma took a name in a picture's text for a person in the picture.** It only gets the text and can't see anything. Code
  now recognises such questions and reminds Gemma of that.
- **My budget guess was far off:** 35–50 % of a week for the plan. After the first three pieces it looked more like 15 %.

### The fair test with public Hindi conversations (finished at 05:11)
Today's speech model on strangers it has never heard, about 21,400 words of clean audio (940–947):

| Kind of speech | Words wrong |
|---|---|
| Read aloud | 9.8 % |
| One person talking freely | 13.7 % |
| Two people on the phone | 22.5 % |
| The same calls with echo and noise, like a phone on a table | 35.4 % |
| Your own recordings, for comparison | 27 to 35 % |

- **The weak spot is the beginning.** In phone calls, one in three first words of a turn is wrong or missing. Replies of one or
  two words fail 36 % of the time. We thought our own cutting of the audio might cause it.
- **But cutting differently doesn't help enough.** The best of the other ways, a more sensitive voice detector, was 1.2
  points better. Our bar, written down before, was 1.5. Adding a bit of sound around each piece looked harmless on
  clean speech and made it 1.4 points worse at the table. So today's settings stay, and training is the next hope.
- **Now we have a stand-in for your recordings.** The calls with echo and noise lead to almost the same mix of mistakes as your
  car recording: 56 % wrong words in both, 34 and 32 % dropped words. So we can choose between trained models with thousands
  of strangers' words and keep your corrected lines for the last exam. Not covered yet: two people talking at once.
- **The oldest part of the collection doesn't count.** The model was 5 points better on it, so it had very likely learned from
  it. That's like an exam with questions the pupil has seen before.
- **Our own ruler was bent in one place:** it counted साठ (sixty) and साथ (with) as the same word, so that mistake never showed.
- **One download was stopped.** Auto mode didn't let the Hindi chat fetch the trainable model, because your yes had only
  reached it through another chat. It didn't look for a way around that. It rebuilt the model from the file Trace already uses;
  98.6 % of its answers are the same, so training can start.

### A language model for Hindi: tried and dropped (945)
The idea: a small program that knows which Hindi words usually follow each other, to help the speech model choose.

| Words wrong | Today | With it |
|---|---|---|
| Strangers on the phone | 22.5 % | 20.8 % |
| **Your 60 corrected lines** | **26.9 %** | **30.3 %** |

- **Why it's dropped:** in your lines it fixed 68 words and broke 195. It had learned from the same collection as the strangers'
  test, so it knew how those people talk and bent your family's words towards that.
- **What this teaches us:** better on public speech alone proves little. That goes for the trained model too, so your own lines
  stay the exam that decides.
- **Ready for training:** 42.7 hours of transcribed Hindi, without anyone who speaks in the test. On 16 Dec we had 15 minutes.

### Training: the first small trial (finished at 06:55)
The speech model learned from 1.5 hours of public Hindi, in about 35 minutes on the PC. The first question was whether this
works at all.

| Words wrong | Today | After the trial |
|---|---|---|
| Strangers, like a phone on a table | 26.2 % | 25.6 % |
| Only the phone calls among them | 35.4 % | 34.2 % |
| **Your 60 corrected lines** | **26.9 %** | **27.7 %** |

- **The method works:** the training runs, saves, and goes on after a stop. The first save couldn't be read again, because one
  number was stored in a form that the strict loader refuses. That is fixed, and only 8 minutes were lost.
- **But this model doesn't go into Trace.** The bar is 1.5 points better on your lines, and it got 0.8 worse. It drops fewer
  words (238 instead of 259), but writes more words that nobody said (106 instead of 82).
- **That doesn't prove training is useless.** 1.5 hours is little; we have 42.7. But one pass over all of it takes about 8
  hours, and these numbers don't justify that yet. Is the small gain more than chance, and where do the extra words come
  from? The answer is in the morning's entry.

### What we learned
- The fast build has now broken two features without any error message. What works in the normal build has to be tried again in
  the fast one, on a phone.
- **Summaries were only ever tested on a made-up conversation,** never on a real one. That gap is now in the plan.
- **Our 45 test questions hide some transcript mistakes,** because they were written from the transcripts themselves.
- **The two copies of the app pay off:** the risky part was tried where nothing could be lost.

### Still open
- The microphone test needs a daytime hour, because it plays clips out loud.
- The phone checks are over for tonight, and Trace never crashed. Two small faults are left: after Back, ticked search results
  stay ticked, and Undo after "Make checklist" was once saved only when the note was left. About 15 checks run again after
  the next installation.
- The bug hunt's fixes are tested on the PC only, and a few of them have no test of their own. Some screens were only
  skimmed, and six suspected bugs aren't proven yet. A second round looks at both.
- Whether training can help on your own recordings. The first small trial didn't.
