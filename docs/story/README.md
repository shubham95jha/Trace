# The story of Trace

*The short version, about 6 minutes. It covers 2 to 25 December 2026. What happens after that is in the diary, [diary.md](diary.md).*

## What Trace is

An app for your Pixel 9 that remembers for you: notes, voice notes, long conversations in Hindi, screenshots and tasks. You can search
all of it and ask questions about it. Everything happens on the phone. The app can't even open an internet connection.

It has been built by many Claude chats, mostly at night. This story explains how it got here: what we wanted, what we tried, what went
wrong, and why it is the way it is. You can read the chapters in any order.

## The chapters

| | Chapter | Minutes | The question it answers |
|---|---|---|---|
| 1 | [The start and the big choices](01-start-and-big-choices.md) | 6 | Why Kotlin, why no internet? |
| 2 | [Hearing Hindi](02-hearing-hindi.md) | 7 | Why are one in three words wrong, and what did we try? |
| 3 | [Who said what](03-who-said-what.md) | 6 | Why does it confuse people? |
| 4 | [Gemma](04-gemma.md) | 7 | Why does Ask get things wrong, and what were the garbled numbers? |
| 5 | [Finding things](05-finding-things.md) | 5 | How does "milk" find "दूध"? |
| 6 | [Never losing anything](06-never-losing-anything.md) | 6 | What happened on 22 December? |
| 7 | [Tasks, reminders and the watcher](07-tasks-and-watcher.md) | 5 | When is AI worth it, and when is plain code better? |
| 8 | [How it looks](08-how-it-looks.md) | 4 | Why was it redesigned twice? |
| 9 | [How we work](09-how-we-work.md) | 6 | How do many chats build one app, and where do our rules come from? |

No time? Read 4 and 6. They have the best stories.

## When: what happened

| Day | What happened |
|---|---|
| Wed 2 Dec | The first drawing of three screens |
| Fri 4 Dec | The first code, at 01:03. The big choices. Three speech models tested on your voice |
| Sat 5 Dec | Voice notes, search by word, backups, app lock, recording of conversations |
| Sun 6 Dec | Search by meaning, Ask, summaries, reading text in screenshots, the watcher. A test tap connects a phone call |
| Mon 7 Dec | You correct seven minutes by hand, the first honest score: 33 % of words wrong. The nightly backup runs once, then stops |
| Tue 8 Dec | First redesign. Reminders. The stopped backup is noticed. Two mistakes in telling speakers apart are fixed |
| Wed 9 Dec | Checklists, pinned notes. Three other Hindi models tested, all worse |
| Thu 10 Dec | Pictures in notes, daily digest, error log, filters. You begin to use the app daily and let Claude decide |
| 11 – 14 Dec | Nothing was saved |
| Tue 15 Dec | Pages for people. You judge a list of open promises: 14 of 33 right, so it isn't built |
| Wed 16 Dec | A day of measuring. Ask goes from 22 to 31 of 45. For Hindi nothing helps: not noise removal, not louder sound, not a new model |
| 17 – 21 Dec | Nothing was saved. On 20 December the app freezes in Ask |
| Tue 22 Dec | The busiest day: second redesign, tasks, titles, general chat, timeline. Late in the evening an older version goes over newer data, and the app crashes at every start |
| Wed 23 Dec | Morning card, AI filter for messages, a big test with made-up notes. You say: improve what is there first |
| Thu 24 Dec | The garbled numbers are solved. Ten ways to lose or break something are closed. A third copy of the app just for testing |
| Fri 25 Dec | The copy you use daily becomes the fast one. The holiday plan begins |

## Six decisions that shaped everything

1. **Everything on the phone, no internet.** Privacy that doesn't depend on a promise. The price: only small AI models fit, and they make
   more mistakes. ([Chapter 1](01-start-and-big-choices.md), Decisions 2 and 4)
2. **Kotlin, although you know JavaScript.** Most of the app is recording, AI models and night jobs, not screens. For those you'd need
   Kotlin anyway. ([Chapter 1](01-start-and-big-choices.md), Decision 3)
3. **Never throw data away when the database changes.** Decided on the first day, and it probably saved your notes on 22 December.
   ([Chapter 6](06-never-losing-anything.md), Decision 11)
4. **Keep what the model heard next to what you corrected.** That made it possible to measure, to learn from your corrections, and
   perhaps one day to train a model. ([Chapter 2](02-hearing-hindi.md), Decisions 84 and 161)
5. **Code for facts, AI for language.** Counting, dates and tasks are done by normal code, because the AI got 1 of 8 such questions
   right. ([Chapter 4](04-gemma.md), Decision 498)
6. **Measure first, with the bar written down before.** It stopped at least four ideas that sounded good and would have made the app
   worse. ([Chapter 9](09-how-we-work.md))

## The biggest mistakes

- **Testing on the PC and believing it.** Ask garbled numbers on your phone for 18 days. We had suspected the phone's graphics chip on the
  second day and didn't follow it up. ([Chapter 4](04-gemma.md))
- **An older version over newer data,** after 11 installs in 71 minutes on the copy you use every day. ([Chapter 6](06-never-losing-anything.md))
- **A backup that stopped without a word,** because Claude had asked you to delete the folder it was writing to.
  ([Chapter 6](06-never-losing-anything.md))
- **A tap that connected a phone call.** ([Chapter 9](09-how-we-work.md))
- **Fixes that broke right words.** What Trace learned from your corrections had changed 104 correct words, in a check of your
  own data. You noticed it, Claude didn't. ([Chapter 2](02-hearing-hindi.md))
- **Building faster than testing.** On 24 December, 53 checks were waiting for you. ([Chapter 9](09-how-we-work.md))

## Where it stands on 25 December

- **Good:** search (the right note among the first three in 91 of 93 tests, with made-up notes), and keeping your data safe.
- **Fair:** Ask on your own notes, 29 of 45 right.
- **Weak:** Hindi transcripts. Depending on the recording and how you count, 27 to 35 % of the words are wrong. This matters most, because
  summaries, Ask and search all read the transcripts.
- **Waiting:** the real Trace still runs the version of 5 December.

## How to look something up

The numbers in brackets are decisions. To print one, for example 805, in Git Bash:

`awk -v a=805 -v b=805 '/^## [0-9]+\. /{n=$2+0;p=(n>=a&&n<=b)} p' docs/DECISIONS.md`

Names, amounts and the content of your notes and recordings are left out on purpose.
