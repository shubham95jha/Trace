# 4. Gemma: summaries, answers and garbled numbers

*5 to 24 December 2026. About 7 minutes.*

## What we wanted

Two things: a short English summary of a long Hindi conversation, and "Ask": you type a question, and Trace answers from
your own notes and shows which note the answer came from.

Both need a *language model*, the kind of program behind ChatGPT, but small enough for a phone. We chose Gemma 4 E2B from Google: one
file of 2.6 GB, free to use, and it runs in a library that uses the phone's graphics chip. (Decisions 49 and 53)

## How Ask works, and why like this

A small model is good at reading and bad at remembering. So Ask never says "what do you know about X?". It works like an exam with
open books:

1. The search finds the pieces of your notes that fit the question.
2. They go into the prompt, numbered, with the instruction to answer only from them.
3. Gemma writes, and marks each statement with the number of the note.
4. Normal code checks those numbers and turns them into links.

The limit is the *context*: Gemma reads at most 4,096 *tokens* (pieces of words) at a time. That is a few pages. A long
conversation doesn't fit. So for summaries it is cut into parts, each part gets notes, and the notes are merged. For
42 minutes that took 8 calls. (Decisions 54 and 112)

## Four problems with small models, and the ways around them

**It answered in the wrong script.** You type Hindi in Roman letters, but Gemma replied in Devanagari, although the
instructions said otherwise. Small models follow the nearest instruction best. So the rule moved to the last line, right
after the question. Then it answered in English instead: our rule said "Roman (English) letters", and Gemma held on to the word
"English". Now it says "typed in a-z letters". (Decisions 140 and 157)

**It can't count or add.** Of 8 questions like "how many" or "how much in total", it got 1 right. No prompt fixes that. So plain code now
finds the amounts, adds them, and shows each line with its note. The same goes for dates: code reads "last week" and turns
it into two dates. (Decisions 491 and 498)

**It breaks on emoji.** On 23 December we found on the PC that a 😂 in the text crashes the whole program that runs Gemma. On the
phone that would be Trace itself. The log doesn't say where exactly the mistake sits. All text now passes through one function
that turns emoji into words like "(laughing)" before Gemma sees it. Your notes aren't changed. (Decision 720)

**It repeats itself.** Sometimes it writes the same line until its limit. Trace now notices and stops it. (Decision 551)

## The garbled numbers: a mystery of 18 days

This is the best detective story of the project.

- **6 December:** a note said "at 11". Ask answered "at 111". The first guess was that Gemma mixed up the square brackets of times and
  of source numbers. The brackets were changed. (Decision 155)
- **7 December:** still "111". The same question ran 20 times on the PC, and all 20 answers were right. So we suspected the phone's
  graphics chip, but couldn't prove it. As a safety net, code now compares each number with the notes. It missed the "111", because
  that number happened to occur in another note. The check became stricter: only the note named in that sentence counts.
  (Decisions 159 and 180)
- **24 December:** finally a proper test on the phone itself, with made-up notes:

| 30 questions with long prompts | Right | Answers with a number that was never in the notes |
|---|---|---|
| Graphics chip, 16-bit numbers (as before) | 20 | 17 |
| Graphics chip, 32-bit numbers | **29** | **0** |

By default the chip calculates with 16-bit numbers, to be faster. If you know `float` and `double` in Java, this is one step below
`float`. With short prompts that is enough. With long ones digits come out wrong, probably because small rounding errors pile up. The
fix was one setting. It costs up to half as much time again for long answers, and 0.7 GB more memory. (Decision 805)

**What Claude got wrong:** every score until then had been measured on the PC, while you used the phone. The suspicion was
written down on 7 December and nobody followed it up for 17 days. Summaries written before the fix can still contain wrong
numbers: four of nine had suspicious ones.

## Is Ask any good? The real test

At first Ask was tried with a few made-up questions. On 16 December Claude wrote 45 questions about your real notes,
with the right answers, and graded the results by hand. You haven't checked these questions yet, as far as we know.

| When | Right | Partly | Wrong |
|---|---|---|---|
| 16 Dec, start | 22 | 9 | 14 |
| 16 Dec, dates, counting and sums done by code | 29 | 6 | 10 |
| 16 Dec, rows of a typed plan shown with their heading | 31 | 6 | 8 |
| 22 Dec, a newer copy of your notes | 29 | 6 | 10 |

It has been stuck at 29 since. On made-up questions the score is 101 of 102, but the rules were tuned on exactly those. A fresh
set of 16 gave 12 right. Trust the 29 more than the 101. (Decisions 527, 532, 592, 738 and 741)

## What we tried that didn't help

- **A bigger model.** Gemma 4 E4B, 3.5 GB. The same score, twice: 22 of 45 before the improvements, 29 of 45 after. It took two to three
  times as long. So we kept the small one. (Decisions 499 and 528)
- **Other ways of choosing the pieces of text.** Four variants. Each fixed one answer and broke another. (Decision 530)
- **Memory cards.** At night, Gemma would turn each note into short facts, which Ask then reads. It sounds clever and was high on the
  list. 16 % of the cards were wrong, and Ask got worse: 26 or 28 instead of 29. Not built. (Decisions 590 and 591)
- **A list of open promises from conversations.** You judged the result yourself on 15 December: 14 of 33 were right, and the bar was
  22. Not built. Shorter suggestions made from the summary did pass, with 8 of 9 right. (Decisions 381 and 481)

**Why it is stuck.** On 24 December we sorted the 16 questions it doesn't get right. The wrong note was found in 0 cases. In 6, the
right note was found but not the right piece of it. In 7, Gemma had the text and misread it. In 2 the transcript was wrong, and
in 1 the answer was spread over many notes. So better search over notes wouldn't help. Better transcripts and summaries might.
(Decision 740)

## Freezes and crashes

- **16 December:** Android stopped the app while it was writing a summary and preparing notes for search at the same time. Two heavy
  models were running at once. An early decision had said that must not happen, but no code enforced it. Now there is one lock, like
  `synchronized` in Java. We could not prove that this was the cause. (Decision 552)
- **While looking for it** we found a second mistake: leaving Ask in the middle of an answer could free Gemma's memory while it was
  still in use. (Decision 553)
- **20 December:** the app froze while answering. With each new piece of a word the whole answer was worked out and drawn again, on
  the same thread that handles your taps. It's the same as blocking the event loop in JavaScript. Now that work happens in the
  background and the screen updates about 8 times a second. (Decision 550)

## A second chat, without your notes

Since 22 December there is also a general chat with Gemma. It is a separate screen on purpose, so that you always know whether an
answer comes from your notes or from what the model happens to know. It has no internet and gets facts wrong: of 18 general
questions about India, 14 were right. (Decisions 499 and 570 to 573)

## Still open

- **Summaries of real conversations were never properly tested,** only a made-up one. On 25 December one turned out to mix up two
  facts.
- **The 45 questions run on the PC.** They haven't been scored on the phone yet.
- **Can Gemma look at pictures?** It can. On test images, reading the text first was better, 27 against 23 of 27, and faster. Photos
  without text are untested. (Decisions 373 and 374)
