# Map: Hindi transcript quality, correcting, My fixes, unsure words

Recording, speakers and summaries: `docs/map/conversations.md`.

## Where things are
- **Making the text** (`speech/…/`): `ConversationTranscriber` (pipeline), `HindiText` (sentence breaks, "?",
  digits, money), `Romanizer` (Devanagari → "kal meeting hai"), `IndicCtc` and `OwnIndicConformer` (Trace's own decoder
  with a score per word; only used when unsure words are on).
- **Correcting** (`app/…/correction/`): `LineCorrection` (what a correction teaches, common words, applying fixes, carrying
  corrections over), `FixContext` (a one-word automatic fix on a real word applies only next to the words it was learned with), `WordAlign`
  (lines two versions up), `LineDiff` (preview colours), `Checked` (lines you corrected or said are right, where to go on).
- **Glue:** `Conversations.correctLine`, `learnFrom`, `setFixMode`, `applyFixes`, `previewAlways`, `retranscribe`,
  `unplacedCorrections`, `splitIfMarked` in `app/…/conversation/Conversations.kt`.
- **UI:** `CorrectLines.kt` (`CorrectingPage`: line by line; `CorrectDialog`), `ConversationActivity` (`LearnedCard`, `UnplacedDialog`), `FixListActivity` (My fixes,
  `AlwaysFixDialog`), `UnsureWords` (underline; `ENABLED = false` on main).
- **Tables:** `fixes`, `correction_events` (history; `FixContext`, "not placed", `Checked` and the Timeline read it; same text before and after = "this line is right", 910), and in `conversation_segments`:
  `text` (the model's words, never changed), `correctedText`, `correctedBy`, `correctedSpeaker`, word scores.

## How a correction works
1. You edit one line in Roman letters. `WordAlign` compares it with the old line and finds changes of up to 3 words.
2. Each change becomes a fix, "X → Y": automatic, or only suggested when X is an everyday word or stands in
   3 or more other lines.
3. "Always fix this" first shows the lines it would change. Everyday words never become automatic without it.
4. Fixes always start from the model's own words, so a deleted fix leaves nothing behind. Switching or deleting one redoes
   every conversation; a new one redoes the open one, the others when opened. New rules for applying: raise `FIX_RULES`.
5. After "Transcribe again", corrections move to the new line covering the same stretch. Any that fit nowhere are shown.

## Don't break
- Compare words through `WordAlign.key`, not plain equality or `LooseRoman` alone: "hai" and "he", "nhi" and "nahi" are
  one word here. A fix never changes digits, but it can change a number written as a word.
- A fix must never touch a line you corrected or said is right (912), also not one from a moment ago: `updateFixListLines` looks again (991).
- Turning `UnsureWords.ENABLED` on changes the decoder for real. It is a phone test first, then the user's decision.
- Family recordings and what's made from them stay in `local-audio/`: no transcript text in commits, tests or chat.

## Judging a change to the transcript
Use the replay bench: 60 corrected lines, 15.6 min (`docs/map/benches.md`, "Transcripts"). **Chance alone moves the score by
about ±0.7 points** (501). Adopt a change only if it is at least 1.5 points better than runs that change nothing. Today:
about 27–35 % of words wrong, depending on recording and scoring. Of the errors about half are wrong words and 38 % are
dropped words, mostly small ones in quiet, short turns. Names are only 4 % (245).

## Dead ends
| Tried | Result | Decision |
|---|---|---|
| Louder audio; other cutting, padding, voice-detector settings | no gain or worse | 250, 502, 503 |
| Blank penalty in decoding | dropped words turn into wrong ones | 504 |
| Hinglish Swift on the unsure pieces | even a perfect chooser gains nothing | 505 |
| Two noise removers | both make it worse | 507 |
| IndicConformer 600M, Omnilingual, Qwen3-ASR 0.6B, Nemotron 3.5 | all worse than today's model | 350–352, 509, 650 |
| Gemma cleaning up the text | 18 words fixed, 41 broken | 167 |
| Boosting the user's names | names are only 4 % of errors | 166, 245 |
| Training that ignores a stranger's voice | a night: 9 % fewer extra words, 20 asked | 981–983 |
| Beam search with the user's own words, or favouring them | 0.05 points better, which is chance | 780 |

**What could still work:** another microphone setting (test ready, 870–873), better microphone placement, unsure words as a correcting aid (506), fine-tuning once there are
2+ hours of corrected audio (508; 19 minutes so far, 781).

## Tests
`:app` `correction/*Test`, `UnsureWordsTest`, `SpeakerSplitTest`. `:speech` `HindiTextTest`, `RomanizerTest`,
`IndicCtcTest`, `SelfCheckTest`. `FixContextReport` and `FixKeysReport` are measuring reports that skip without private data.

## Decisions
Punctuation 83–84 · scoring and correcting 160–174 · error breakdown, everyday words, split lines 245–247, 250 · My fixes 324–326 · model
bake-off 350–352, 650 · transcript lab 500–509 · fixes in context 510–514 · line by line 910–913 · unsure words 540–543 · "Always" dialog 564–565 ·
"name:-" lines 630–638.
