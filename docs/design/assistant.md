# Assistant: a chat beside Ask for notes, general questions and actions (proposed, 2026-12-16)

**What of this is in the app:** General chat (section 14), and section 10's filters and sums, which went into Ask
(`docs/map/ask.md`). The rest, meaning Gemma carrying out actions, action cards and follow-ups in Ask, was only measured.

Decisions 490–499. Bench code: `tools/summary-bench`
(modes `asktest` and `assist`) and `scripts/ask-lab/` (export, scoring, unit tests). The real test set is private,
in `local-audio/ask-testset-2026-12/` (never in git); the synthetic command and general-knowledge cases are in
`tools/summary-bench/assistant-cases/`.

## In short

- **Today's Ask, on your real notes: 22 of 45 right** (17 of 40 answerable questions, and all 5 that the notes
  can't answer), 9 half right, 14 wrong. [measured, PC]
- **The biggest cause is retrieval, but not the way you'd guess.** Ask finds the right note 39 times out of 40.
  What it misses is the **piece** of a long note that holds the answer: 9 of the 23 misses. Next: counting and sums
  (5), Gemma misreading a piece it was given (4), wrong words in the transcript (3), and a date filter Ask doesn't
  apply (2).
- **Moving pieces around doesn't fix it.** A selection that puts more answer pieces in front of Gemma (31 of 37)
  gave *worse* answers (19 right): E2B reads summaries well and raw Hinglish transcript badly. Narrowing to the
  right notes did help (3 misses right), and that is what filters from the question do.
- **Gemma 4 E2B can drive actions.** LiteRT-LM 0.20.1 has native function calling (Gemma 4's own tool format).
  On 40 commands (English, Hinglish, Hindi) it picks the right action **38 times out of 40**, but gets
  every field right only 26 times, because **its dates are wrong more often than right** (7 of 17, even with a
  calendar in the prompt). With dates read by rules in code instead, **37 of 40** commands come out fully right.
- **Routing** (is this about my notes, a general question, or an action?): Gemma gets **22 of 24** right in about a
  second; a keyword router gets 19. Both of Gemma's misses are note questions with nothing personal in them.
- **General knowledge**, 18 easy, checkable India facts: 14 right, **2 confidently wrong** (said as surely as the
  right ones), 2 non-answers. So general answers need a label.
- **Gemma 4 E4B vs E2B on the same set:** **the same 22 of 45** (4 better, 3 worse), and about 3 times as long
  per answer (PC, back to back; Google's phone numbers say 2.4–2.9×). It reads a long piece more carefully but says
  "couldn't find" more often. General knowledge no better (13 of 18). Not worth switching now (§11).

**Ask build order** (Ask comes first, 16 Dec): (1) date, type and person filters taken from the question, in
code, to narrow the notes; (2) counting and sums in code, with the lines shown; (3) romanize the question's
Devanagari keywords and count real tokens. Keep E2B. Details at the end.

---

## 1. The test set (decision 490)

45 questions written from a copy of Trace dev's database backup of 15 Dec (before v12): 81 notes, 80 of them
indexed for meaning search, 255 pieces. They are questions you would really ask about what is in there. Most of the
notes are about one family event in early December (an invitation card screenshot, a 42-minute car conversation
imported twice, a task-plan note, a talk with Papa, voice notes, bills), so most questions are too.

| Kind (a question can have several) | Count |
|---|---|
| One fact | 21 |
| A person ("what did Papa say about…") | 10 |
| A date or time ("last week…", "on the 11th") | 9 |
| Counting or sums | 8 |
| "Summarize everything about X" | 7 |
| Hinglish | 13 |
| Hindi in Devanagari | 2 |
| Not answerable from the notes | 5 |

Each question has the expected answer, the note(s) it comes from, and the exact line (the "evidence") that holds the
answer, so retrieval can be checked without Gemma. **You check the set later** (`testset.json`); I wrote the answers
from the notes, and a few depend on my reading of a transcript (which speaker is Papa, for example).

Grading is by hand, three grades: right, half right (some of it, or right with a wrong extra), wrong. Each miss gets
one main cause:

| Cause | Meaning |
|---|---|
| retrieval | the note or the piece with the answer never reached Gemma |
| misread | the piece was in front of Gemma and the answer is still wrong |
| transcript | the note itself has the wrong words (speech or OCR error) |
| many_notes | needs counting, a sum, or a list across many notes |
| filter | needs a date, type or person filter that Ask doesn't apply |

## 2. Baseline: today's Ask, run on the PC (decision 491)

**How:** the bench compiles the app's own Ask code (`AskRetrieval`, `AskPrompt`, `AnswerStyle`, `NumberCheck`,
`Citations`, `VectorIndex`) and copies `AskViewModel.retrieve` step by step: same filters, same 30-piece vector
search, same keyword ranking and RRF, 6 sources, 1,500 / 2,400 token budgets, same prompt, sampler and answer caps.
Same model files (Gemma 4 E2B, EmbeddingGemma 2). The PC's query vectors match the phone's stored vectors (cosine
0.9992). Differences: CPU instead of the phone's GPU, and "today" fixed at 15 Dec 22:00.

| Result | Count |
|---|---|
| Right | **22 / 45** (17 / 40 answerable + 5 / 5 not answerable) |
| Half right | 9 |
| Wrong | 14 |

| By kind | Right |
|---|---|
| Not answerable: says "couldn't find" | 5 / 5 |
| One fact | 11 / 21 |
| Person | 6 / 10 |
| Hinglish | 7 / 13 |
| Date | 4 / 9 |
| Summary of everything | 2 / 7 |
| Counting / sums | 1 / 8 |
| Devanagari | 0 / 2 |

**Misses by cause (23):**

| Cause | Misses | What they look like |
|---|---|---|
| retrieval | **9** | all "right note, wrong piece": a line from the plan or Papa's talk that never got in |
| many_notes | **5** | "how much did I spend…", "how many conversations…", "the whole schedule" |
| misread | **4** | the invitation card's two columns mixed up; a venue left out; one answer looped until the 700-token cap |
| transcript | **3** | ₹ read as 7 by OCR ("7599" for 599); a name heard as "ke hit"; "Mid Town" heard wrong in a summary |
| filter | **2** | "last week" answered from a talk outside last week; "what did I note on the 11th" |

The "couldn't find" gate never fired (every question had some source), but all 5 unanswerable questions got the
fixed "I couldn't find…" sentence from Gemma. That part works.

### Why the right piece doesn't get in

Retrieval found an expected note for 39 of 40 questions but put **the piece with the answer** in front of Gemma
for only **28 of 37** (37 questions have one evidence line). Three things push it out:

1. **Summaries come before second pieces.** Round 2 adds the summaries of the top two conversations, up to 500
   tokens each, before any note gets a second piece. On a 1,500-token budget that is up to two thirds of it, and a
   summary of a 42-minute talk rarely has the exact line asked about.
2. **Depth is filled note by note.** Round 3 gives the first long note every piece close to its best one before the
   next note gets anything. The 6-piece plan note got one piece (578 characters) in several questions.
3. **The same recording is there twice** (the car conversation was imported twice), so two of six slots and their
   summaries carry the same talk.

**What changes it** (retrieval only, no Gemma, checking whether the evidence line is in the sources):

| Variant | Note found | Piece found |
|---|---|---|
| Today (max 6, 1,500 tokens) | 39 / 40 | 28 / 37 |
| Max 3 sources | 33 / 40 | 23 / 37 |
| Max 4 sources | 37 / 40 | 26 / 37 |
| 2,400 tokens for every question | 39 / 40 | 30 / 37 |
| Summaries only when no piece of that note matched ("nosum") | 39 / 40 | 30 / 37 |
| Depth by best piece across all notes ("global") | 39 / 40 | 29 / 37 |
| Skip a note whose best piece is ≥ 0.95 like an earlier pick ("dedupe") | 39 / 40 | 28 / 37 |
| **nosum + global** | 39 / 40 | **31 / 37** |
| nosum + global + dedupe | 39 / 40 | 31 / 37 |
| "Oracle": only the expected notes allowed (like "Ask about these") | 40 / 40 | 33 / 37 |

Fewer sources is worse; a bigger budget helps a little; **nosum + global** puts the most answer pieces in front of Gemma.
Dedupe changes nothing on this set. A duplicate recording is still worth catching, but at import time ("this looks
like a recording you already have"), not in Ask.

**But the answers don't follow the piece count.** Gemma ran on all 45 with each variant (the same input gives
the identical answer, checked by repeating 3 questions, so every change below comes from the change in sources):

| Variant (answers, all 45) | Right | Better than today | Worse than today |
|---|---|---|---|
| Today | 22 | — | — |
| nosum + global | **19** | 2 | **8** |
| global only (summaries kept; sources change on 7 questions) | 22 | 0 (one answer stops looping) | 0 |

Why nosum + global made things worse:

- **Gemma reads a summary much better than raw transcript.** Without the summary, the same fact has to be read from
  Hinglish speech-to-text ("svaagat maala pachaas chhar chhar pheet vaali baarah…"), and E2B misreads it: a question
  today's Ask answers from the summary became wrong, and two right answers picked the wrong time from a longer
  piece.
- **Raw transcript has more tokens per character** than the estimate the budget uses. Two detailed questions went
  over Gemma's 4,096-token window and failed with an error (4,271 and 4,329 tokens). Today's Ask never goes over
  (largest prompt 3,696 tokens), but any change that adds transcript must count real tokens.
- The piece check counted a fact as found whether it sat in a summary or in raw transcript; for Gemma that is not
  the same thing.

**So the piece problem is not solved by moving pieces around.** What did help was narrowing the notes: the oracle
run (only the right notes) made 3 misses right. In real use, narrowing comes from filters taken from the question
(date, type, person; §10). And a better transcript (the transcript lab) makes every raw piece easier to read.

**The oracle run** shows what is left once retrieval is right. With only the expected notes allowed: 2 misses become
right (the photographer's time, one person's task list), 2 become half right, but 2 stay wrong with the piece in
front of Gemma (a count read from a long Hinglish transcript, the envelopes line read vaguely), and sums still say
"couldn't find". One count comes out right ("how many voice notes are empty?"), but only because the oracle lets
in just those six notes: that is what a type filter would do (§10). So fixing retrieval turns about half of its 9 misses into right answers; the rest is
the model or the transcript.

Two smaller retrieval findings:

- **Devanagari questions miss keywords.** A Devanagari question word never matches the romanized note text ("तिलक"
  vs "Tilak"), because Ask romanizes sources for Gemma but not the question's keywords. Romanizing the question's
  keywords too is a small fix.
- **English question, Hinglish note.** "Envelopes" never matches "lifafe". Meaning search should bridge that and
  doesn't, for short lines inside long transcripts. A small list of common Hinglish words for things (lifafa,
  maala, mehndi, naashta…) next to the keywords would help; not measured.

## 3. Ask and the Assistant: two screens, one engine

You asked (16 Dec) for an Assistant chat **beside** Ask, sharing one engine, with Ask first. So:

- **Ask** stays what it is: questions about your notes, answers with citations. It gets the retrieval and
  code-before-Gemma work (§2, §10) first.
- **Assistant** is a second chat that uses the same Gemma, the same retrieval and the same filters, and adds a
  router, general answers and actions. A notes question typed there gets the same answer Ask would give.
- One engine: one loaded Gemma serves both (one heavy model at a time); each screen keeps its own prefilled
  conversation (Ask's prompt, the tools prompt).

Inside the Assistant, three kinds of answer:

```
message ─► router ─┬─ notes   ─► (filters from the question) ─► retrieve ─► Gemma ─► answer with [1] [2] citations
                   ├─ general ─► Gemma, no notes ─► answer labelled "From Gemma's general knowledge…"
                   └─ action  ─► Gemma with tools ─► action card ─► Do it / Edit ─► done, with Undo
```

The Assistant looks like Ask (one thread), but each answer shows which kind it is. You can always override:
long-press an answer → "Search my notes instead" / "Answer from general knowledge" / "That was a command".

## 4. Routing (decision 492)

24 mixed messages (9 about notes, 9 general, 6 actions; English and Hinglish).

| Router | Right | Notes | General | Action | Time (PC) |
|---|---|---|---|---|---|
| Keyword rules, no model (action verbs, then "my / I / Papa / kaha…", else general) | 19 / 24 | 6 / 9 | 7 / 9 | 6 / 6 | 0 |
| **Gemma, one-word reply, 105-token prompt read once** | **22 / 24** | 7 / 9 | 9 / 9 | 6 / 6 | 1.2 s |
| Gemma, reply forced to one of the three words (`ResponseFormat.regex`) | 22 / 24 | 7 / 9 | 9 / 9 | 6 / 6 | 3.5 s |

Forcing the word changed nothing (Gemma already answers with one word) and was three times slower on the PC.

Gemma's two misses are the same kind: a question about the notes with nothing personal in it ("When is the
tilak ceremony?", "Who is <a name from the notes>?"). Only the notes know these are about the notes. Checking
words against the notes doesn't settle it either: general questions share words with them too ("wedding",
"Diwali", "dal").

Two "general" messages need live data ("kal ka weather", "aaj sensex"); Gemma routes them to general, where it
would make something up. Code catches them first.

**Proposed router:**

1. **Code first:** live-data words (weather / mausam, news, score, sensex / share price, train status, "aaj ka
   rate") → a fixed "Trace has no internet" reply. A plain sum ("18% of 4,999") → code.
2. **Gemma's one-word router** for the rest (notes / general / action).
3. **Safety net for general:** if a word that is rare in the notes (a name, an event) appears in the question,
   the general answer gets a chip: "Your notes mention *tilak* (6 notes). Answer from notes?" Retrieval for the
   chip is the same cheap step Ask does first (~0.1 s).
4. **You can always switch** an answer: long-press → "From my notes" / "General answer" / "That was a command".

## 5. Actions through native tool calls (decision 493)

**LiteRT-LM 0.20.1 has native function calling.** `ConversationConfig(tools = …)` takes tool declarations (OpenAPI
JSON), LiteRT-LM writes them into Gemma 4's own `<|tool>declaration:…<tool|>` format, and the reply comes back as
`Message.toolCalls` (name + arguments), not as text to parse. `ToolChoice.Required` is meant to force a call (it
didn't always, see below); `automaticToolCalling = false` means **nothing runs by itself**: the app gets the call
and decides. There is also constrained decoding (`ResponseFormat.json(schema)`, `ResponseFormat.regex(…)`), so a
JSON answer can be forced to fit a schema.

12 tools, the size of what an assistant in Trace would need: `create_reminder` (text, date, time, repeat),
`cancel_reminder`, `create_note`, `make_note_from` (last conversation / current note / selected / search),
`append_to_note`, `tick_item`, `tag_notes`, `delete_notes` (query, type, only empty, date range), `merge_notes`,
`rename_speaker`, `pin_notes`, `search_notes` (query, type, date range, person). Their declarations and the system
text take 1,305 tokens (1,522 with a calendar); they are read once and reused (`prefillPrefaceOnInit` +
`Conversation.clone()`), so each command costs only its own ~20 tokens of reading.

40 commands (20 English, 15 Hinglish, 5 Devanagari Hindi), "now" = Tue 15 Dec 2026, 22:00. Checked: right action;
every field right (dates, times, repeat, type, tag, names); dates and times right relative to now.

| Variant | Right action | Action + every field | Dates and times right | Median time (PC CPU) |
|---|---|---|---|---|
| Native tool calls | 38 / 40 | 25 / 40 | 5 / 17 | 2.1 s |
| Native tool calls + a 15-day calendar in the prompt | 38 / 40 | 26 / 40 | 7 / 17 | 2.1 s |
| One JSON object, constrained to a flat schema, + calendar | 36 / 40 | 19 / 40 | 6 / 17 | 3.2 s |
| JSON asked for in the prompt (no constraint), + calendar | 36 / 40 | 19 / 40 | 7 / 17 | 5.3 s |
| **Native tool calls, dates from rules in code (§6)** | 38 / 40 | **37 / 40** | 17 / 17 | 2.1 s + ~0 |

By language (native + calendar): English 18 / 20 right action, Hinglish 15 / 15, Hindi 5 / 5; all fields 12 / 20,
10 / 15 and 4 / 5. Hinglish and Hindi are not the problem; dates are.

What goes wrong besides dates (native, with code dates):

- "Merge these two notes": no tool call; Gemma asks which notes. `ToolChoice.Required` did **not** force a call.
  The card can do the same ("Which notes? Select them").
- "Add eggs and bread to my shopping list" → `create_note` instead of `append_to_note`. A card that says "New
  note: shopping list" shows the mistake; Edit can switch it to the existing list.
- "is note ko pin kar do" → query "note" instead of "this note". On the note's own screen the app knows which note.

Both JSON variants were worse than native tool calls, even with the dates from code (31 and 27 of 40 vs 37).
Forced to fill one flat schema, Gemma writes things like "Please provide the last conversation…" as the new note's
text and leaves out "repeat". Native tool calls keep each tool's own
required fields, and the format is the one Gemma 4 was trained on.

## 6. Dates and times (decision 494)

**Gemma can't be trusted with dates.** Errors seen: "2026-16-12" (day and month swapped: 5 times, every time with
the calendar in the prompt, which writes "Wed 16 Dec 2026"), "this Saturday" → the Saturday after, "every
Monday" → a date in the past, "in 2 hours" → "24:00" on the wrong day, "agle mahine 5 tarikh" → the 5th of this
month, "har mahine 10 tarikh" → 10 Dec (already past). The calendar helped a little (5 → 7 of 17) and costs 217
tokens.

**Rules in code do it instead.** `scripts/ask-lab/when.py` (a prototype; in the app it would be a small Kotlin
class) reads date, time and repeat from the user's own message, relative to now:

- English: today, tonight, tomorrow, day after tomorrow, this / next / on Saturday, 25 December, in 2 hours,
  in half an hour, at 7:30 pm, every Monday, every day, the first of every month, next month on the 5th;
- Hinglish: aaj, kal, parso, subah / dopahar / shaam / raat, N baje, saadhe / sava / paune N, aadhe ghante baad,
  N minute mein, har Sunday, roz, har mahine N tarikh, agle mahine N tarikh, shukravar, pichle hafte;
- Hindi in Devanagari: the same words and Devanagari digits;
- looking back (search, delete, tag): kal = yesterday, last week / pichle hafte = Mon–Sun before this week,
  "November" = that month, a weekday = the last one.

A bare hour follows how people talk: 1–6 means afternoon or evening, 7–11 morning, unless subah / shaam / raat
says otherwise. "Next Friday" means Friday of next week; that one is ambiguous in speech, so the card always shows
the date it found ("Fri 25 Dec, 19:30").

| Set | Right |
|---|---|
| The 17 dated commands (rules written after seeing them) | 17 / 17 |
| 32 new phrases written after the rules, first run (`when-heldout.json`) | 32 / 32 |

I wrote both sets, so this proves the rules are easy to get right, not that they cover how you talk. Your own
commands are the real test: every miss becomes one more rule and one more test. Gemma still decides the action and
the words ("call Papa"); only date, time and repeat come from the rules.

## 7. Action cards: Do it, Edit, Undo (decision 495)

- **Every action is a card**, never done straight from Gemma's reply. The card says in plain words what will happen
  and to what: "Remind you **Wed 16 Dec, 9:00**: call Papa", "Tag **7 notes** #bills" with the first few titles and
  "show all", "Delete **6 empty voice notes**" with the list. Buttons: **Do it**, **Edit** (the same fields as a
  small form; dates as a date picker), **Cancel**.
- **The app finds the notes, not Gemma.** Gemma only fills the search words, type, date range or person; the app
  runs that search with the same code as Search's filters (decisions 460–463) and shows exactly the notes it will
  touch. A wrong guess is visible before anything happens.
- **Undo after every action**, in the chat ("Done. Undo") and in the snackbar: delete goes through the existing
  delete-with-Undo path; tag → remove that tag from those notes; reminder → cancel it; rename speaker → rename back
  (decision 391's rename is reversible); merge keeps the original notes until Undo is no longer offered.
- **No silent bulk delete, ever.** Delete always shows the list; more than 10 notes needs a second, explicit tap
  ("Delete 23 notes"). Deleting never happens from a general or notes answer, only from a card.
- **Actions only come from your own typed (or spoken) words, never from note text.** When Gemma has tools it never
  sees note contents; when it reads notes it has no tools. A screenshot or forwarded message that says "delete all
  notes" is just text in a note. This is the main defence against prompt injection, and it costs nothing.
- **Repeating reminders don't exist yet.** Reminders today are one-off and belong to a note (decisions 310–311).
  "Every Monday remind me to pay the milk bill" needs a repeat field and a re-schedule after each ring. Small, but
  a real feature, not just a prompt.
- **What a card can't do offline:** send a WhatsApp message or place a call. Trace could open the dialer with a
  number (`ACTION_DIAL`, no permission needed), but finding "Papa" in contacts needs `READ_CONTACTS`; not proposed.

## 8. General knowledge (decision 496)

18 India-specific facts with one checkable answer (capitals, Aadhaar / PAN / IFSC / PIN lengths, GST split, who
runs UPI, the national anthem, IST, Republic Day, Bharat Ratna, number of states, Chandrayaan-3's landing date,
temples and rivers). Gemma alone, a short "no internet, say if unsure" prompt, graded by hand:

| Result | Count |
|---|---|
| Right | 14 / 18 |
| Confidently wrong | **2 / 18** ("Agra is famous for jalebi and peda" for petha; Mahakaleshwar "in Nashik" for Ujjain, with a confident extra sentence) |
| Didn't really answer | 2 / 18 (the GST split: "check your bill"; an STD code: "I don't have information") |

About 1 answer in 9 is wrong and sounds exactly as sure as the right ones; the prompt's "say if unsure" didn't
catch either. Median 5.1 s on the PC (21 tokens out). On harder or more local questions the wrong rate will be
higher, not lower: these were easy, well-known facts.
E4B on the same 18: 13 right, 3 confidently wrong (§11), so a bigger model doesn't remove the need for a label.

- A general answer is **always labelled**, above the text: "From Gemma's general knowledge, no internet, may be
  wrong." No citations, and it never mixes with note answers in one reply.
- Things that need live data get a fixed answer without calling Gemma: weather, news, scores, share prices,
  train status, today's rates. "Trace has no internet, so it can't know today's weather."
- Arithmetic ("18% of 4,999") is done by code when the message is a plain sum; Gemma is weak at it.

## 9. Follow-ups within 4k tokens (decision 497)

Today every Ask question starts fresh. A chat needs "and what time?" after "when is the tilak?". With a 4,096-token
window (sources 1,500–2,400, prompt ~300, answer 350–700) there is room for **a few hundred tokens of history** when
the answer is a detailed one (about 700), more for short answers. Not a long chat.

- **Keep the last answer's sources** for the next question if it is a follow-up (short, starts with "and", "aur",
  "uska", "what about", has a pronoun and no new name or topic). The same notes are read again, so "what time?"
  goes to the same plan note.
- **Carry the last 2 turns** as one line each (question + first sentence of the answer), ~100–150 tokens.
- **Rewrite only when needed:** if the follow-up has no topic of its own, retrieval uses "previous question +
  this one" as the search text (code, no extra Gemma call). A Gemma rewrite step costs a second call (≈2–4 s on
  the phone); not worth it at first.
- **Bigger context** (Gemma 4 supports far more than 4k): every extra 4k tokens costs more memory for the cache and
  more prefill time (4k tokens of prompt ≈ 7–25 s at the phone's 150–630 tok/s). Stay at 4k until a follow-up test
  shows we need more.
- Actions as follow-ups ("do the same for screenshots", "no, 10 baje") need the last card's fields: the card is
  kept and the new message edits it ("time = 10:00").

## 10. Code before Gemma: filters, people, counting and sums (decision 498)

Seven of the 23 misses (many_notes 5 + filter 2) are not reading problems at all; a small question parser in code
fixes them better than any model:

- **Dates:** "last week" / "pichle hafte", "yesterday" / "kal" (past tense), "on the 11th", "in November",
  "this month" → a date range applied as Ask's scope before retrieval (the same check as Search's date chip).
- **Types:** "voice notes", "screenshots", "photos", "conversations", "recordings", "bills" → Search's type filter.
- **People:** names from the people table (v12: Papa, Mummy, …) → a person filter on conversations where that
  speaker is named, and the speaker's lines get priority when choosing pieces. (On the v11 copy used here, Papa
  was still "Speaker 1", which is part of why person questions scored 6 / 10.)
- **Counting:** "how many / kitne / kul kitne" → a database count with the same filters, shown with the list
  ("8 conversations: 6 Dec, 7 Dec ×3, …"). Gemma isn't called.
- **Sums:** "how much did I spend on X / total kitna" → find amounts (₹ and Rs patterns) in the matching notes, add
  them in code, show each line with its note so you can check. OCR reads ₹ as 7 sometimes ("7599"); the sum shows
  the line so you catch it.
- **"Everything about X" / schedules:** many notes → summarize note by note (conversations already have summaries),
  then one combining step. Slow (≈10 s a note on the phone), so it is a "Detailed answer" button, not the default.

## 11. Gemma 4 E4B vs E2B (decision 499)

You approved downloading E4B to test (16 Dec). File: `gemma-4-E4B-it.litertlm` from
`litert-community/gemma-4-E4B-it-litert-lm` (commit 80a37bb, Apache 2.0, not gated), 3,486,040,064 bytes, SHA-256
`5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d`, the published hash; in
`local-models/gemma-4-E4B-2026-12-16/`. Same bench, same retrieval, same prompt; only the model file changes.

**Before measuring, from the miss causes:** a bigger model can't fetch a piece that never reached it, can't count
notes it never saw, and can't fix wrong words in a transcript. That leaves the 4 misreads. But §2 adds a twist: E2B
reads raw Hinglish transcript badly, and some "retrieval" misses had the fact there in raw form. If E4B reads raw
transcript better, it could help more than the cause table says. That is what the run tests; it didn't: on raw
transcript E4B was better once and worse twice.

**Measured (PC, all 45 questions, same retrieval and prompts; grades in the private `labels-e4b.json`):**

| | E2B (today) | E4B |
|---|---|---|
| Right | 22 | **22** |
| Half right | 9 | 9 |
| Wrong | 14 | 14 |
| Better than E2B / worse | — | 4 / 3 |
| Misses by cause | retrieval 9, many notes 5, misread 4, transcript 3, filter 2 | retrieval 9, misread 5, many notes 5, transcript 2, filter 2 |
| "Couldn't find" on answerable questions | 5 | 7 |
| PC prompt reading (prefill), back to back | 375 tokens/s | 108 tokens/s (3.5× slower) |
| PC writing (decode), back to back | 19.5 tokens/s | 9.5 tokens/s (2× slower) |
| PC time per answer (median), back to back | 8 s | 24 s (3×) |
| File | 2.59 GB | 3.49 GB |

- **Better** where it had to read a long piece carefully: every fact about Kajal's mehndi (E2B fell into a
  repetition loop), "Mid Town" where E2B copied the summary's mishearing, the mandap on the evening of the 9th,
  and the 10 am call (it found the line; the name is garbled in the transcript).
- **Worse:** it said "couldn't find" for the henna cones with both right notes in the prompt (E2B was right) and
  for the tent talk, and it pasted a raw transcript line instead of answering the aloo and paneer price. For the
  tilak envelopes it said "two" with confidence, where E2B said it couldn't find.
- **The same on both:** every retrieval, counting and filter miss. Neither can add up the screenshot amounts
  (both read OCR's "₹26" as 726).

Speed on the PC was measured back to back on the same 10 questions (E2B, E4B, E2B), because other sessions load
this PC: the same E2B run read 185 tokens/s at one moment and 375 thirty minutes later. Both models gave the same
answers on every repeat. PC memory isn't comparable between the two runs (the CPU backend maps and copies weights
differently), so memory below comes from published numbers.

**Phone estimate, from E2B's measured Pixel 9 numbers.** Google's published phone numbers put E4B at 2.4–2.9×
slower than E2B (GPU and CPU); the PC back to back says 2× for writing and 3.5× for reading the prompt. So about
3 times as long: a typical Ask answer (2,400 tokens in, 25 out) ≈ 25 s instead of ≈ 8 s (range ≈ 15–60 s instead
of ≈ 6–18 s), writing ~5–6.5 tokens/s instead of 12.6–15.9. Memory: E2B uses 2.2–2.4 GB on the GPU; E4B ≈ 3.0–3.3 GB
(file 1.35× bigger; published CPU peak 3.3 GB vs 1.7 GB). It fits in the Pixel 9's 12 GB, with less room beside the
speech models.

**General knowledge (the 18 India facts of §8):** E4B got 13 right (E2B 14). Checked by hand: 3 confidently
wrong (Indore "in mahanadpur state", Indore's STD code "0755", which is Bhopal's, and Ujjain "on the Mahanadi") and
2 vague non-answers; E2B had 2 confidently wrong and 2 non-answers. On these questions the bigger model is not
more reliable, so the "general answer" label stays either way.

**My honest opinion: not now.** Same 22 of 45; it swaps which questions it gets right, and on the phone each
answer would take about 3 times as long (≈ 25 s instead of ≈ 8 s). It helps exactly where expected (reading a long piece it was given),
and that is a small share of today's misses. Keep the file on the PC. After the filter and counting steps, re-run
both models (only the model path changes); if misreads are then the largest cause, test E4B on the phone.

## 12. What is not possible offline

- Anything live: weather, news, cricket scores, share prices, train running status, today's petrol price.
- Looking things up: web search, opening a link's content, checking a fact Gemma isn't sure about.
- Sending: WhatsApp or SMS messages, emails, calls (the dialer can be opened; contacts need a permission).
- Anything about the world after Gemma's training cut-off.

Everything else (notes answers, reminders, lists, tags, renames, general explanations, translations, small
drafts) works offline; quality is the limit, not the internet.

## 13. Cost: speed, memory, battery

Phone numbers from Ask today (Pixel 9 GPU, measured in `docs/design/ask.md`): load 4.6–5.5 s (45 s the very first
time), prefill 150–630 tokens/s, decode 12.6–15.9 tokens/s, memory 2.2–2.7 GB while answering.

| Step | Work | Phone estimate | PC (CPU) measured |
|---|---|---|---|
| Keyword router | code | 0 s | 0 s |
| Gemma router | ~15 tokens in, 1–2 out (its 105-token prompt pre-read) | ≈ 0.5–1 s | 1.2 s median |
| Tool declarations (once per chat) | 1,305 tokens | ≈ 2–9 s, hidden while you type | 4.4 s |
| A command | ~17 in, ~33 out (median) | ≈ 2.5–3.5 s | 2.1 s median |
| A notes answer (E2B) | ~2,400 in, ~25 out (median; up to 300 when detailed) | ≈ 8 s typical, 6–18 s | 8–16 s median, depending on the PC's load |
| A notes answer (E4B) | the same | ≈ 25 s typical, 15–60 s | 24 s median (E2B 8 s back to back) |
| A general answer | ~20 in, ~20–60 out | ≈ 3–6 s | 5.1 s median |

- **Memory:** one model, the same as Ask (2.2–2.7 GB). The assistant needs two prefilled conversations (notes
  prompt, tools prompt); LiteRT-LM's `clone()` shares the engine and its weights. How much each conversation's
  cache adds is not measured; check the PSS with both open on the phone before building. Keep one "heavy model at a
  time" (speech and Gemma never loaded together).
- **Battery:** a command is about 33 decode tokens, a fraction of a notes answer; a dozen commands a day is noise.
  The cost is the same as Ask: a few seconds of GPU per answer, and heat only in long sessions.

## Build order

1. **Filters from the question, in code**: date, type and person (reusing Search's filters and people) to narrow
   the notes Ask reads. Fixes the 2 filter misses, and narrowing to the right notes turned 3 retrieval misses right
   in the oracle run.
2. **Counting and sums in code**, with the matching lines shown: the 5 "many notes" misses; neither E2B nor E4B
   can do them (E2B got 1 of 8 counting questions). Amounts from screenshots need care: OCR reads "₹" as "7".
3. **Small retrieval fixes**: romanize the question's Devanagari keywords (a Devanagari word never matches the
   romanized notes); count real tokens before adding transcript to a prompt. Leave the summary order as it is
   (§2), and keep E2B (§11).

After these, re-run the set. The 9 retrieval misses (the right note, the wrong piece) are the largest cause left
that no step above fixes fully; finding the right piece in a long note needs its own experiment, judged by answers
(for example English words against romanized Hindi: "envelopes" vs "lifafe").

Assistant (after Ask): **action cards through native tool calls**, starting with reminders (with repeat), create
note, append to a list, tag and search. Bench: right action 38 of 40, fully right 37 of 40 with dates from the rules
(§5–6). Delete, merge and rename come after, each with its own card and Undo.

Then: the router and general answers in the Assistant chat, follow-ups.

With your focus on Ask and transcription (16 Dec), steps 1–3 are Ask work and come now; the Assistant waits until
Ask answers well on this set. Better transcripts (the transcript lab) help Ask too: 2–3 misses come straight from
wrong words, and raw transcript is where both models misread.

## 14. Built: the general chat, v1 (22 Dec, decisions 570–576)

What was built, and where it moved from the plan above:
- **A separate "Chat" screen**, not one box that routes (§3–§4). It is opened from the home ⋮ menu, under "Ask
  your notes". It answers from Gemma's general knowledge only, with streamed answers, follow-ups and "New chat".
  The chat lives in memory only (no database change).
- **The label** sits above every answer: "From Gemma's general knowledge: no internet, may be wrong or out of
  date." (§8).
- **Follow-ups (§9 changed):** whole earlier turns go into the message, oldest dropped first, counted with
  PromptTokens to fit 4,096. An earlier answer is kept up to 1,500 characters. This replaces the plan's one line
  per turn.
- **No router yet:** a question that looks like it's about your notes (my/mera/maine, "I wrote", "notes mein", a
  People name) gets a one-tap "Ask your notes instead", which opens Ask with the question. The chat still answers.
- **Not in v1:** actions (reminders, lists: they wait, because Gemma gets dates wrong), live-data replies (§4, code first), and
  saved chats.
