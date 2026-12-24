# Map: Ask your notes, General chat, Gemma

Gemma 4 E2B runs on the phone through LiteRT-LM. **The logic is pure Kotlin in `:ai`**; `:app` holds screens and glue.
The PC bench uses the same classes, but `AskTestBench` repeats the steps of `AskViewModel.answer` by hand: change both.

## Where things are
- `ai/…/ask/`: `AskFilter` (dates, kinds, people read from the question; chips), `AskDates`, `CodeAnswers` (counts,
  sums), `MoneyLines` (amounts), `TaskLists` ("my tasks today"), `TaskSources` (Tasks as a source), `AskRetrieval` (which
  notes, which pieces), `AskPrompt` (all wording), `AnswerStyle` (language, length, budgets), `PromptTokens` (fits 4,096),
  `AnswerStream` (screen updates, stops runaways), `NumberCheck`, `Citations`, `AskImage`.
- `ai/…/`: `LlmEngine` (`LiteRtLlm`: load, generate, close), `GemmaText` (emoji guard), `NativeModels` (lock).
- `ai/…/chat/GeneralChat.kt`: General chat prompts, and `NotesHint` ("Ask your notes instead").
- `app/…/ask/`: `AskViewModel` (the flow, in `answer()`), `AskTurns` (list rules), `AskActivity`, `AskParts` (UI),
  `AskScope` ("Ask about these", one #tag), `AskImages`, `QuestionListener` (mic). `app/…/chat/`: General chat's screen.
- `app/…/ai/AiServices.kt`: one Gemma for the whole app; `withGemma`, `acquireGemma`, `releaseGemma` count users.
- `app/…/feedback/`: 👍/👎 kept in `no_backup/feedback/feedback.jsonl`, never backed up.

## How one question is answered (`AskViewModel.answer`)
1. `AnswerStyle.of(question)`: language, short or detailed, note budget (1,500 or 2,400 tokens).
2. Which notes may be used: one note (`limitTo`), a scope, or all notes not waiting for a transcript.
3. `QuestionFilters.parse`: date, kind, people. A filter that matches nothing is dropped, and Ask says so.
4. `CodeAnswers.answer`: counts, sums and task lists are answered **by code, without Gemma** (never with an image).
5. `AskRetrieval.select`: meaning + keywords (also romanized), at most 6 notes. `TaskSources.match` adds matching tasks; for
   "did I already…?" Gemma reads only the notes and code adds the task's state (742).
6. `PromptTokens.fit` shrinks the notes until prompt and answer fit 4,096 tokens.
7. `AskPrompt` → Gemma → `AnswerStream.collect` → `NumberCheck` → `Citations`.

Of a note, Gemma reads `Note.textWithImage` in a–z letters. The title stands last in it, but `AskPrompt.userMessage` moves
it into the label, before the text (741). Search counts positions in that text, so for a new order change `AskPrompt`, not
`Note`. Boxes become "(done)" only when the question asks what's done or left. Each question is answered on its own; only General chat carries earlier turns.

## Don't break
- Prompt text changes answers in surprising places. Run `asktest` before and after any change to `AskPrompt`,
  `AskRetrieval` or `AnswerStyle` (`docs/map/benches.md`), and count both newly right and newly wrong answers.
- Every string that reaches Gemma goes through `GemmaText.forPrompt` (inside `LiteRtLlm`). One emoji crashes the whole
  app in LiteRT-LM 0.20.1, not just the answer.
- Gemma runs in full precision on the phone's GPU (805). Half precision is faster but garbles numbers in long prompts.
- Native work takes `NativeModels.heavy`. Order: generation lock → heavy → engine lock. Searches don't take it.
- The indexer waits while Gemma answers. Closing Gemma waits until the running answer has stopped.
- Answers are always in Roman letters, in the question's language. `[n]` in the prompt is only for citations.
- Sums, counts and task lists stay in code. Gemma never words a number it worked out itself.
- An answer comes only from the notes. If they don't have it: "I couldn't find that in your notes."
- A rule tuned on the made-up questions can hurt real ones. The 45 real ones decide, except on titles and tasks (none there).

## Tests
`:ai`: one test class per file above in `ai/src/test/…/ask` (e.g. `AskRetrievalTest`, `CodeAnswersTest`), plus
`GeneralChatTest`, `GemmaTextTest`. `:app`: `AskTurnsTest`, `FeedbackLogTest`.

## Where it stands, and dead ends
- 101 of 102 made-up questions; the user's real ones 29 right, 6 partly, 10 wrong of 45, unchanged by 740–745. Of the 16,
  none found the wrong note: 6 got the wrong piece, 7 were misread (740).
- **Tried, no gain:** Gemma 4 E4B (499, 528), four other ways to pick pieces (530), memory cards (590–592), moving pieces around (491), speaker names, line breaks, transcript first (743).
- Designed but not built: actions through tool calls and one-word routing (492–496, `docs/design/assistant.md`).

## Decisions
Basics 53–56, 100–103 · language and length 140–144, 155–158 · number check 159, 180 · one note 236 · screen 290–296, 855 ·
image 430–434 · scope 465–467 · assistant lab 490–499 · filters, sums, prompt size 520–533 · freeze and crash fixes
550–556 · tasks 560–563 · General chat 570–576 · ratings 580–586 · emoji guard 685, 720–721 · tasks, months, ticks 730–739 · titles,
"did I?" 740–745 · precision 805. Design: `docs/design/ask.md`, last four sections.
