# Map: Ask your notes, General chat, Gemma

Gemma 4 E2B runs on the phone through LiteRT-LM. **The logic is pure Kotlin in `:ai`**; `:app` holds screens and glue.
The PC bench's `AskTestBench` repeats the steps of `AskViewModel.answer` by hand: change both.

## Where things are
- `ai/…/ask/`: `AskFilter` (dates, kinds, people read from the question; chips), `AskDates`, `CodeAnswers` (counts,
  sums), `MoneyLines` (amounts), `TaskLists` ("my tasks today"), `ReminderAnswers`, `TaskSources` (Tasks as a source), `FollowUps`
  ("and tomorrow?"), `AskRetrieval` (which notes, which pieces), `AskPrompt` (all wording), `AnswerStyle` (language, length, budgets), `PromptTokens` (fits 4,096),
  `AnswerStream` (screen updates, stops runaways), `NumberCheck`, `Citations`, `AskImage`.
- `ai/…/`: `LlmEngine` (`LiteRtLlm`: load, generate, close), `GemmaText` (emoji guard), `NativeModels` (lock).
- `ai/…/chat/GeneralChat.kt`: General chat prompts (with a picture's text, 930), `NotesHint`.
- `app/…/ask/`: `AskViewModel` (the flow, in `answer()`), `AskTurns` (list rules), `AskActivity`, `AskParts` (UI),
  `AskScope` ("Ask about these", one #tag), `AskImages` (also the chat's), `QuestionListener` (mic). `app/…/chat/`: General chat's screen.
- `app/…/ai/AiServices.kt`: one Gemma for the whole app; `withGemma`, `acquireGemma`, `releaseGemma` count users.
  `GemmaUsers`: Gemma stays a minute after Ask or the chat, while Trace is on screen and memory isn't needed.
  `GemmaRoom`: background work asks `roomForGemma()` before it loads Gemma (920).
  `GemmaLoader`: loading, "Try again". `GemmaWork`: what a question waits for.
- `app/…/feedback/`: 👍/👎 kept in `no_backup/feedback/feedback.jsonl`, never backed up.

## How one question is answered (`AskViewModel.answer`)
0. `FollowUps.of`: a short follow-up is searched and counted as last question + this one (`full`), the last answer's notes
   first, two earlier turns in the prompt. Any other question is answered on its own.
1. `AnswerStyle.of(question)`: language, short or detailed, note budget (1,500 or 2,400 tokens).
2. Which notes may be used: one note (`limitTo`), a scope, or all notes not waiting for a transcript.
3. `QuestionFilters.parse`: date, kind, people. A filter that matches nothing is dropped, and Ask says so.
4. `CodeAnswers.answer`: counts, sums, task lists and reminders are answered **by code, without Gemma** (never with an image).
5. `AskRetrieval.select`: meaning + keywords (also romanized), at most 6 notes. `TaskSources.match` adds matching tasks; for
   "did I already…?" Gemma reads only the notes and code adds the task's state (742).
6. `PromptTokens.fit` shrinks the notes until prompt and answer fit 4,096 tokens.
7. `AskPrompt` → Gemma → `AnswerStream.collect` → `NumberCheck` → `Citations`.

Of a note, Gemma reads `Note.textWithImage` in a–z letters. The title stands last in it, but `AskPrompt.userMessage` moves
it into the label, before the text (741). Search counts positions in that text, so for a new order change `AskPrompt`, not
`Note`. 

## Don't break
- Run `asktest` before and after any change to `AskPrompt`,
  `AskRetrieval` or `AnswerStyle` (`docs/map/benches.md`).
- Every string that reaches Gemma goes through `GemmaText.forPrompt` (inside `LiteRtLlm`). One emoji crashes the whole
  app in LiteRT-LM 0.20.1.
- Gemma runs in full precision on the phone's GPU (805). Half precision garbles numbers.
- Native work takes `NativeModels.heavy`. Order: generation lock → heavy → engine lock. Searches don't take it.
- The indexer waits while Gemma answers; closing Gemma waits for the answer.
- Answers are always in Roman letters, in the question's language. `[n]` in the prompt is only for citations.
- Sums, counts, task lists and reminders stay in code.
- An answer comes only from the notes. If they don't have it: "I couldn't find that in your notes.", with a button to the General chat.
- A rule tuned on the made-up questions can hurt real ones. The 45 real ones decide.

## Tests
`:ai`: one test class per file above in `ai/src/test/…/ask` (e.g. `AskRetrievalTest`, `CodeAnswersTest`), plus
`GeneralChatTest`, `GemmaTextTest`. `:app`: `AskTurnsTest`, `SavedChatTest`.

## Where it stands, and dead ends
- 101 of 102 made-up ones; the user's real ones 29 right, 6 partly, 10 wrong of 45. Of those 16: 6 got the wrong
  piece, 7 were misread (740).
- **Tried, no gain:** Gemma 4 E4B (499, 528), other ways to pick pieces (491, 530), memory cards (590–592), speaker names (743).
- Not built: actions through tool calls, one-word routing (492–496, `docs/design/assistant.md`).

## Decisions
Basics 53–56, 100–103 · language and length 140–144, 155–158 · number check 159, 180 · one note 236 · screen 290–296, 855 ·
image 430–434 · scope 465–467 · assistant lab 490–499 · filters, sums, prompt size 520–533 · crashes
550–556 · tasks 560–563 · General chat 570–576 · ratings 580–586 · emoji guard 685, 720–721 · tasks, months, ticks 730–739 · titles,
"did I?" 740–745 · precision 805 · no dead ends 890–899 · chat images 930–932. Design: `docs/design/ask.md` (end).
