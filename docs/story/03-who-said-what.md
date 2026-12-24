# 3. Who said what

*5 to 22 December 2026. About 6 minutes.*

## What we wanted

A transcript without names is hard to follow. Trace should write "Me", "Speaker 1", "Speaker 2" next to each line, and later
real names.

**How it works, in short.** One small model listens for changes of voice. A second one turns a stretch of speech into a
*voiceprint*: a list of 512 numbers that describes how a voice sounds. Two voiceprints are compared, and the result is a number.
Close to 1 means very alike, close to 0 means nothing in common. If the number is above a limit, Trace says "same person".

Almost everything in this chapter is about where to put such limits. Think of `if (similarity > 0.6)`, where nobody can tell you
the right number.

To know who "Me" is, you speak for 12 seconds once. Only the voiceprint is kept, not the audio. (Decisions 60 and 62)

## 151 people in one car

The first setting came from a clean test clip with five voices, and worked there. Then came the first real conversation, 42
minutes in a car with about six people. Trace found **151 speakers**. In a noisy car, the same person sounds a bit different
all the time.

We tried several values for the limit on the first ten minutes. At 0.9 (this one works the other way round: higher means
"merge more") the number of people was close to right. So 0.5 became 0.9 on 6 December. (Decision 60)

Still, there were 18 speakers. The extra ones had one to five short paragraphs each: the same people in noisy moments. So
anyone who hardly speaks is now joined to the most similar main speaker. If nobody is similar enough, the line
gets a "?". **We preferred "?" to a guess, because a wrong name is worse than no name.** (Decisions 74 and 131)

One main speaker too many was left. One voice had been split in two within the same ten minutes. A small rule repaired that: two
voices that are at least 0.8 alike are the same person after all. Now it was right, and we thought it was done. The
entry itself said how thin the evidence was: one recording, one group, one car. (Decisions 130 and 133)

## Two people who sound alike

On 7 December you recorded a three-minute chat with someone whose voice is close to yours. **Every line was "Me".** The new limit
of 0.9 had put both of you into one person before the comparison with your voice even started.

So we measured again, with both recordings:

| Limit | The car (should be 3 main speakers) | The short chat (should be 2) |
|---|---|---|
| 0.775 | 4, wrong | 2, right |
| **0.8** | **3, right** | **2, right** |
| 0.825 | 3, right | 1, wrong |
| 0.9 (before) | 3, right | 1, wrong |

We took 0.8, together with a new rule for how long someone has to speak to count. It works for both, but its neighbours on either
side each fail one. The entry calls it "a working point, not a safe range", and gives its own confidence as low
to medium. (Decisions 215, 216 and 218)

## The friend who wasn't there

That night a second recording failed too: an English chat with a friend, almost three minutes, again all "Me". The voices
were quite different this time. So the limit wasn't the cause.

The cause was the cutting. Trace cuts the audio at pauses, into pieces of up to 20 seconds, and gave each piece to whoever
spoke most in it. Your friend's replies were about two seconds long and sat inside your pieces. They lost every time.

**First fix:** cut the audio where the speaker changes. It found the friend, but made the Hindi text worse, from 36.4 % to 38.0 %
wrong words, because the speech model needs the words around a word. **Second fix:** let the model hear the whole piece
and afterwards sort the words by their time. Same text as before, right speakers. This one was built. (Decisions 220 to 223)

## A better model?

We had written down that changing the limits again would only fit them to the recordings we had. The next step had to be a better
voiceprint model. On 10 December four others were tested: two from a project called WeSpeaker and two from 3D-Speaker. The biggest is
almost four times the size of today's.

With the settings of today, our small model got 3 of 3 conversations right. Two others got 2, one got 1, and the fourth was
dropped after a first test. With settings fitted to them, two reached 3 as well, but no more than that.

The reason is interesting. For the two similar voices, short pieces of speech are nearly a coin toss for *every* model. Two
seconds of a voice simply don't hold enough. So nothing was changed. (Decisions 360 and 361)

**A wrong call on the way:** on 9 December the phone showed "Me" and three others for the car conversation, and we ticked that off
as expected. One day later the test showed that the third is most likely you, split off: that voice is 0.94 to 0.95 alike to
yours. Two others would have been right. We left it, because repairing it means changing a limit for one recording.
(Decision 364)

## Real names

On 15 December came pages for people. You name a speaker once, and all their lines in that conversation show the name.

Could Trace recognise the same person in the next conversation? It can ask: "Speaker 2 sounds like …?", with Yes and No. It never
decides alone. The limit is strict:

| Limit | Right suggestions | Wrong suggestions |
|---|---|---|
| 0.80 | 69 of 88 | 7 |
| **0.85** | **69 of 88** | **0** |

The price is honest and high: **between different recordings, no pair of the same person reached 0.85.** Not even you, compared with
yourself on another day (0.60 to 0.82). So for now, expect few suggestions. They should get better as you name the same
person more often. (Decisions 390 and 395)

## Correcting by hand

Two things help when Trace is wrong:

- When you correct a line you can also say who said it. (Decision 174)
- You once typed the names into a corrected line yourself, like "me:- … other:- …", and asked for that to become two lines.
  Since 22 December it does. (Decisions 630 to 638)

## Still open

- Similar voices stay hard, and short replies too.
- The evidence is thin: three recordings with known speakers.
- When two people talk at the same time, the words go to one of them.
