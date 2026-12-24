# 2. Hearing Hindi

*4 to 24 December 2026. About 7 minutes.*

This is the part with the most attempts and the fewest wins. It is also the part you called most important.

## What we wanted

You record people talking Hindi, with English words mixed in, in a car or a room. Trace should write down what was said,
on the phone, without internet.

**How we measure it.** *WER*, word error rate: of 100 words, how many are wrong, missing or invented. Lower is better.
Nearly all numbers here come from one real conversation, 42 minutes in a car, of which you corrected parts by hand. That is
the hardest kind of audio: noise, several people, everyone at a different distance from the phone.

**Don't compare numbers from different tables.** The rules for counting changed as we learned, and the PC and the phone
don't hear exactly the same. Inside one table the comparison is fair.

## The first test: three models (4 December)

You recorded five short clips, and three speech models wrote them down on the PC:

| Model | Result |
|---|---|
| IndicConformer (made in India for Hindi, about 200 MB) | clearly best on Hindi; useless on English, 97 % of words wrong |
| Hinglish Swift (small, writes Roman letters) | 25 % wrong on English, the best of the test |
| Hinglish Apex (1 GB) | repeated one syllable 40 times, 5 to 7 times slower than Swift |

So Trace uses IndicConformer for Hindi conversations and Swift for your voice notes. Apex was dropped. The first plan was
to run both on every conversation and pick the better one for each piece. That would have doubled the time and memory, and we
had no good way to pick. (Decisions 7 and 59)

## Better than Google, but not good

The Pixel has Google's own offline speech recognition, so we asked whether to use that instead. On the same recording Google's
text was nicer to read, with punctuation and digits. But it left out a lot: about 5,100 words, against 7,900 from ours. It also
needs an hour for an hour of audio. We kept our own model and copied Google's good idea: simple rules now add sentence breaks,
question marks, and digits for times and money. (Decisions 75 and 83)

Then you corrected the first seven minutes by hand, 1,154 words. That gave the first honest numbers on 7 December:

| | Words wrong |
|---|---|
| Trace | 33 % |
| Pixel Recorder (on a shorter stretch) | 51 % |
| Google's recognizer (on a shorter stretch) | 55 % |

One word in three wrong is not good, even if the others do worse. (Decision 160, project status of 7 December)

## Where the mistakes come from

On 8 December we sorted all 364 mistakes in those seven minutes:

- 63 weren't real mistakes, only the same word in another script or format.
- Of the 307 that remained, 46 % were wrong words and 38 % were dropped words. Names were only 4 %.
- The quietest third of the lines had 39 % errors, the loudest third 20 %.
- Turns under 3 seconds had 44 % errors, turns over 10 seconds 21 %.

So the problem is quiet speech and short replies. It isn't vocabulary. That saved us from building something many people would
have built first: a feature that teaches the model your names. It could have gained about 1 point. (Decision 245)

## Everything we tried

Before most tests we wrote down how much better it had to be, usually 1.5 points. That matters, because of a surprise: adding noise
far too faint to hear changes about 5 % of the words by itself, and moves the score by up to about 0.7 points. Without knowing
that, we would have celebrated luck. (Decision 501)

| Idea | What happened | Decision |
|---|---|---|
| Gemma, the AI model from [chapter 4](04-gemma.md), cleans up the text | fixed 18 words, broke 41 | 167 |
| Gemma only suggests, you approve | 11 to 19 % of suggestions right | 167 |
| Use the sound between the lines | brought back 1 of 116 dropped words | 250 |
| Make quiet parts louder | nothing; the model evens out loudness itself | 502 |
| Cut the audio differently | no better, mostly worse | 503 |
| Push the model to write more | dropped words came back as wrong words | 504 |
| Let Swift do the unsure pieces | even a perfect chooser gains nothing | 505 |
| Two noise removers | 8 and 10 points worse; milder versions no better | 507 |
| Favour your own words and names | 0.05 points better, which is luck | 780 |

And the other speech models. The first three were tested on 9 December, on 8 minutes, where today's model gets 36.3 %:

| Model | Words wrong | Why it lost |
|---|---|---|
| IndicConformer 600M, the newer and bigger one | 47.9 % | weaker on noisy talk |
| Omnilingual 300M | 78.9 % | wrote about half in Urdu script |
| Qwen3-ASR 0.6B | 57.2 % | 22 times slower; some pieces in Korean letters |

(Decision 350)

Two were measured with the later test set, where today's model gets 34.6 %: Nemotron 3.5 on 16 December with 39.8 % at best,
and Qwen3 a second time on 22 December with 59.6 %. The log doesn't say why Qwen3 was tested twice. (Decisions 509 and 650)

**Two lessons.**

1. **Published scores misled us.** Nemotron gets 8.6 % on the standard Hindi test. But that test is one person reading aloud in a
   quiet room. Your recordings are several people talking in a car. (Decision 650)
2. **What sounds better to people can be worse for a model.** The noise removers also ate quiet word endings.
   (Decision 507)

## What did help: your corrections

Since 7 December you can hold a line, correct it, and Trace learns "when the model writes X, you mean Y". This is the "My
fixes" list. (Decisions 161 to 164)

It went wrong twice, both times because a fix was too eager:

- **8 December:** a fix had turned the everyday Hindi word for "morning" into a name, in 15 lines. Now about 90 everyday words are
  never fixed automatically. (Decision 246)
- **16 December:** you noticed that one corrected word was now "corrected" everywhere, also where it had been right. We
  checked every place on a copy of your data. The fixes had been right 379 times and had broken a correct word 104 times. The new
  rule: a one-word fix on a real word only applies next to the same neighbouring words as when you taught it. Result: 368 right,
  10 broken. (Decision 510)

**Unsure words.** The model knows how sure it is of each word, but the library we use throws that away. So Trace got its own small
piece of code that keeps the score, and underlines the doubtful words. About six in ten underlined words really are wrong, against
one in four if you underlined at random. It doesn't make the transcript better. It shows you where to look. It works on the
phone since 25 December and is switched on in Trace dev only. (Decisions 506, 540 and 541)

## What Claude got wrong

- **One recording decided almost everything.** Nearly every idea and model was judged on one car conversation. For differences of
  10 points that's fine. For small ones we can't know whether they would hold elsewhere.
- **"Training isn't possible yet" was partly a missed link.** On 16 December we wrote that the trainable version of the model
  sits behind a login. On 25 December it turned out that its makers also offer it without one. (Decision 508, and
  the [diary](diary.md))

## Still open

- **Training the model on speech like yours.** Our guess was 2 hours of corrected audio as the minimum. On 23 December you had
  19 minutes, and one minute of audio takes about 8.5 minutes to correct. (Decisions 508 and 781)
- **A wider test,** with conversations other than the one in the car.
- **The microphone.** Quiet speech is the biggest problem, so where the phone lies may matter more than any software. A test is
  planned.
