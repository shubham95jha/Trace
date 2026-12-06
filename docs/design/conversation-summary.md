# Conversation summaries (English, on the phone)

Status: built on branch `claude/elastic-shtern-625429` (6 Dec 2026). Measured on the PC only; the phone is not
measured yet (checklist: `S-summary-phone-checklist.md` in the shared notes folder). Decisions 110–119.

## What it does

After a conversation is transcribed, Gemma 4 E2B (the "Ask your notes" model, already on the phone) writes a short
English summary: one or two sentences on what the talk was about, then one bullet per topic with decisions, tasks,
dates, times, amounts and names. It is stored in `notes.summary` (database version 6) and shown on the conversation
screen and the list card. It is also searched (keywords and meaning), used by Ask, exported to Markdown, and backed up.

No Gemma imported → no summary (the conversation screen says how to get one). Import it later → opening Trace starts
the summaries for every conversation still without one, newest first.

## Pipeline

```
ConversationService (foreground, wake lock)
  └─ Conversations.transcribePending()
       ├─ transcribeWaiting()           speech models loaded → all waiting transcripts → models closed
       └─ while summarizeNext():        newest conversation with summary IS NULL
            ├─ < 30 words / no speech → summary = ""   (never tried again)
            ├─ GemmaSummarizer          holds Gemma (shared with Ask), one generation at a time
            │    └─ ConversationSummaryWriter   (:ai, pure Kotlin)
            │         turns → lines → balanced chunks (≤ 2,500 est. tokens)
            │         1 chunk:  FINAL_FROM_TRANSCRIPT                 → summary
            │         n chunks: CHUNK_NOTES × n → FINAL_FROM_NOTES    → summary
            │         (notes too long for one prompt: MERGE_NOTES in groups first, ≤ 3 rounds)
            ├─ setSummary (only if the transcript is still current)
            └─ a new conversation waiting meanwhile? transcribe it first
```

Input to Gemma: one line per turn, `Me: …` / `Speaker 1: …`, tidied Devanagari (`HindiText.format`), consecutive turns
by the same speaker joined. Gemma's context: 4,096 tokens (the shared engine). Token counts are estimated with
`Chunker.estimateTokens`: ¼ token per ASCII character, ½ per Devanagari character. That over-counts Devanagari.

## Measured on the PC (6 Dec 2026)

`tools/summary-bench` (see its README): the real summariser code + LiteRT-LM 0.20.1 desktop build + the real
`gemma-4-E2B-it.litertlm`, CPU only, on this Windows PC. Synthetic Hindi conversation: six topics (a wedding, an
uncle's arrival, a doctor's appointment, a car service, school fees, office work) with ~35 facts, padded with small talk.

| Conversation | Chunks (estimated tokens each) | Calls | Total time | Notes |
|---|---|---|---|---|
| 8,100 words, 395 turns (≈ 42 min) | 7 × ~2,230 | 7 + 1 merge | 97–125 s (4 runs) | each part 8–16 s; merge 24–41 s (long answer) |
| 6,086 words, chunk limit 3,500 | 4 × ~2,870 | 4 + 1 merge | 76 s | bigger chunks fit the context too |
| 2,136 words, chunk limit 3,900 | 2 × ~2,090 | 2 + 1 merge | 41–46 s | |
| 450–535 words | 1 × ~800–950 | 1 | 17–20 s | single call, final format directly |

Model load: 6.2 s the first time, ~1.9 s with LiteRT-LM's cache. No call ever overflowed the 4,096-token context.
The largest single input tried was ~2,900 estimated tokens plus instructions; the hard limit wasn't searched for,
because balanced chunking keeps chunks at or below ~2,250 with the 2,500 setting.

Quality, judged against the ~35 planted facts: every topic and nearly every fact (dates, ₹ amounts, names, times)
reached the 8,100-word summary. What went wrong, and what was changed:

- **Too many bullets:** with "up to 6 bullets" the merge copied all ~23 part notes. "ONE bullet per topic, at most 8"
  gives ~11–13 combined bullets (the model doesn't count strictly; fine for reading).
- **Hindi instead of English:** in 2 of 6 runs a part's notes came back in Devanagari and the merge copied them.
  Fixed by "WRITE ONLY IN ENGLISH … translate" as every prompt's first line, plus one automatic retry when an answer
  is more than 10% Devanagari. The 3 runs after the fix: all English, no retry needed.
- **"The owner":** the model named the phone's owner that way; the prompts now say to call Me "you". It works in
  single-call summaries; after a merge it still often says "Me" or "Speaker 1". Harmless.
- **Who does what** is sometimes swapped (who drives, who pays whom), and a filler phrase is occasionally misread
  ("take her off work" for "take leave"). Inherent to a 2B model reading speaker-labelled Hindi; the screen says
  summaries can contain mistakes.

**Not known yet:** phone speed. The phone's GPU reads (prefill) much faster than this PC's CPU and writes (decode) at a
similar ~13–16 tokens/s (#102), so a 42-minute conversation should take roughly 1–2 minutes there. Unverified. Also
unknown: exact token counts (LiteRT-LM's benchmark counters stay off in the desktop build) and real transcripts with
recognition errors.

## Files

- `ai/src/main/kotlin/app/trace/ai/summary/ConversationSummaryWriter.kt`: chunking, merging, prompts, clean-up.
- `ai/src/test/kotlin/app/trace/ai/summary/ConversationSummaryWriterTest.kt`: fake-model tests.
- `app/.../ai/GemmaSummarizer.kt`: the app's `ConversationSummarizer`, backed by Gemma via `AiServices`.
- `app/.../conversation/Conversations.kt`: when summaries run; `ConversationText.kt`: turns and share text.
- `app/.../data/TraceDatabase.kt` (`MIGRATION_5_6`), `ConversationDao.kt` (queries), `Note.kt` (`summary`, `searchableText`).
- `tools/summary-bench/`: the PC measurement.
