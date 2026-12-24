# 9. How we work, and the accidents behind our rules

*4 to 25 December 2026. About 6 minutes.*

## The setup

You decide the direction. Claude writes the code. But "Claude" isn't one long conversation. It is many separate chats, and each one starts
without any memory of the others. It's a bit like a company where everybody is new every morning. Most rules in this chapter are
about that.

In numbers, from 4 to 25 December: about 460 saved changes, 585 written decisions, 9 days on which nothing was saved, and about 69,000 lines
of Kotlin, tests included. Most of the work happened at night: the busiest hours are midnight to 2 am.

## Many chats at once

**Why:** three features can be built in the time of one. Each chat works in its own copy of the project (a git *worktree* with
its own branch). One of them, the lead chat, merges the results, installs them and plans.

**What went wrong, and the rule that followed:**

- **Two chats used the same decision numbers.** Everything had to be renumbered on 5 and 6 December. Now each chat gets its own
  range. The gaps in the numbers come from that.
- **Two chats could change the database differently.** Now only one may do it at a time.
- **Too many at once.** You set the limit on 6 December: four chats at the same time.
- **The same small parts built three times** ([chapter 8](08-how-it-looks.md)). Now a plan says which files belong to which chat.

## The memory of the project

A chat that knows nothing has to read first. The project's status file and decisions grew, until reading them ate up much of what a chat can
hold.

We measured it on 41 earlier chats. When a chat made its first change, half of what it had taken in was unavoidable, such as the
descriptions of its tools. The rest was mostly reading: typically 23,000 characters of documents and 91,000 of code. Since 24 December there is a small map for each part
of the app, at most 5 KB, and a new chat reads one of them. The status file shrank from 26 to 5 KB. (Decision 810)

**Why write down decisions at all?** Because a new chat would otherwise suggest the same ideas again. Each entry says what we chose,
what we didn't, why, and when to think again. The maps also have a list of dead ends, so that nobody tests the same noise removers again.

## Three copies of the app

| App | What for | Since |
|---|---|---|
| Trace | your real notes; changed only when you say so | 4 Dec |
| Trace dev | the copy you use and test every day | 4 Dec |
| Trace test | made-up notes only; may break at any time | 24 Dec |

**Why three?** Two were planned: one real, one for trying things. But around 10 December you began to use Trace dev for your real daily notes
and corrections. From then on it wasn't a test copy any more. We never cleared it, but we still tried every new version on it: 11 installs in 71
minutes on 22 December, one of which made it crash ([chapter 6](06-never-losing-anything.md)). The third copy came after that.
(Decisions 17, 480 and 826)

## Measuring before building

This may be the most useful habit of the project. Before an idea is built, it's tried on the PC with a fixed test, and **the bar is written
down before the result is known.** Otherwise it's too easy to find a reason why a weak result is good enough.

What it stopped:

| Idea | The bar | The result |
|---|---|---|
| Better Hindi model | 2 points fewer wrong words | all three clearly worse |
| Gemma cleans up transcripts | 3 fixes per new mistake | 0.4 |
| List of open promises | 22 of 33 right | 14 |
| Memory cards for Ask | 36 of 45 right | 28 at best |

Each of these sounded good. Without the test, some of them would be in the app today and make it worse. (Decisions 350, 167, 481 and 590)

**And its limits.** A test only answers what it asks:

- **PC and phone aren't the same.** For 18 days Ask was graded on the PC, while the phone garbled numbers. (Decision 805)
- **One recording isn't the world.** Nearly all Hindi tests used the same conversation. (Decision 501)
- **Tuning on the test flatters.** Ask gets 101 of 102 on the made-up questions its rules were tuned on, and 29 of 45 on yours.
- **It can't measure annoyance.** Most problems you reported were about screens, speed and timing. No PC test sees those.

## The accidents behind the rules

- **A call was answered (6 December).** Claude tests on your phone by sending taps over the cable. One tap came in the same second as
  a call, and the call was connected, most likely by that tap. Now the phone is asked before *every* tap whether a call is ringing or running.
- **The backup that stopped (7 December).** It was Claude's own clean-up task that removed the folder. (Decision 305)
- **The older version over newer data (22 December).** Now one script installs, and at most once a day. (Decisions 820 and 828)
- **"Never uninstall Trace dev".** An automatic Android test normally removes the app afterwards, and all notes with it. One setting
  prevents that. This rule was written on 6 December. We found no record that it ever happened, so it seems to be caution, not a scar.

## Who decides

In the first week you reviewed some decisions yourself. Then you had little time, and asked Claude to decide until the following week. That
arrangement has mostly stayed. 523 of the 585 decisions still carry the word "review", which means that you haven't confirmed them.

That is worth knowing. It isn't a problem for most of them, since they are small. But the big ones deserve a look from you, and the
short list in the [README](README.md) is a good place to start.

Three things always need your yes: the real Trace, downloads, and anything that could delete your notes.

## Too fast

The plan of 24 December says it openly: Trace has grown faster than it has been tested. In 20 days came about 44,000 lines of app code and
18 screens. At that moment 53 checks on the phone were waiting for you.

You had said on 23 December that Trace should first get better at what it already does. So that is the plan now: fewer new features, more finishing.
On 25 December you added that testing is a chore, so the chats should do as much of it as they can.

## Still open

- The upgrade of the real Trace, which has waited since 6 December.
- A safe copy of the signing key (chapter 1).
- Whether many small decisions made without you add up to the app you want. Only using it will tell.
