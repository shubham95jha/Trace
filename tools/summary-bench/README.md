# summary-bench: conversation summaries measured on the PC

A small command-line program that runs Trace's real summariser code
(`ai/src/main/kotlin/app/trace/ai/summary/` and `Chunker.kt`, compiled straight from
the `:ai` module) against the real Gemma 4 E2B model on the PC's CPU, through
LiteRT-LM's desktop build (`litertlm-jvm`, same version as the app: 0.20.1).

It feeds a **synthetic** Hindi conversation (six topics with facts, padded with small
talk; see `Synthetic` in `Main.kt`). Never point it at personal recordings.

It is **not** part of the app's Gradle build (it has its own `settings.gradle.kts`),
because LiteRT-LM's desktop build needs Java 25 while the app builds with Java 17.

## Run

Needs: `local-models/gemma-4-E2B-it.litertlm` (gitignored) and a JDK 25 somewhere on
the PC (e.g. Microsoft's OpenJDK 25 zip, unpacked anywhere).

From the repo root, in Git Bash:

    ./gradlew -p tools/summary-bench run \
      "-Porg.gradle.java.installations.paths=C:/path/to/jdk-25" \
      --args="../../local-models/gemma-4-E2B-it.litertlm 8000 2500"

Arguments: model file, conversation length in words, chunk size in estimated tokens.
It prints the chunks, each call's time, each part's notes, and the final summary.
Results from 6 Dec 2026: `docs/design/conversation-summary.md`.

## Ask replays (decision 159)

    ./gradlew -p tools/summary-bench run "-Porg.gradle.java.installations.paths=C:/path/to/jdk-25" \
      --args="ask ../../local-models/gemma-4-E2B-it.litertlm 4 big old bignocap greedybig huge"

Runs Ask's real prompt code (`ai/.../ask/`) with QA's Vivek note, synthetic other notes and the real Gemma.
Each variant is asked N times, and any answer with a number not in the notes is marked WRONG.
- `big` / `huge`: main's prompt with a ~1,100- or ~2,900-token conversation.
- `old`: 6cc5524's prompt.
- `nocap`: no answer cap.
- `greedy`: topK 1.

- `img`: QA's notes plus a pending-bill note, with a synthetic shop bill attached as an image's text (decision 432).
  `ASK_IMAGE` replaces the bill.

Environment variables:
- `ASK_Q` / `ASK_NOTE`: change the question or note.
- `ASK_BACKEND=gpu`: try the GPU. On Windows this needs `dxcompiler.dll`, which this PC doesn't have.

## Suggested reminders and digests (decisions 380-389)

    ./gradlew -p tools/summary-bench run "-Porg.gradle.java.installations.paths=C:/path/to/jdk-25" \
      --args="todos ../../local-models/gemma-4-E2B-it.litertlm <summaries.txt> <out.txt> [runs]"
    ./gradlew -p tools/summary-bench run "-Porg.gradle.java.installations.paths=C:/path/to/jdk-25" \
      --args="digest ../../local-models/gemma-4-E2B-it.litertlm <items.txt> <out.txt>"

- `todos`: TodoPrompt + TodoFilter on summaries separated by `===== <id>` lines; also prints what the watcher's
  rule-based detector finds. `todo-synthetic.txt` holds 4 synthetic summaries with traps.
- `digest`: DigestWriter on one day's items (`=== <time> | <kind>` then the text).
- These two modes were run on **real** summaries and notes from a Trace dev DB copy, on purpose (the measurement
  in decision 381). Such input and output are private: keep them under `local-audio/` (gitignored); the console
  prints only counts.
- This PC has a JDK 25 that Gradle downloaded earlier: `C:/Users/Shubham/.gradle/jdks/eclipse_adoptium-25-amd64-windows.2`.
  Add `--offline` if the network is slow.

## Whole conversations against an answer key (decisions 955-960)
How much of what was said and meant do the summaries hold, and what do they get wrong? Three steps:

1. `--args="talks <gemma.litertlm> <in folder> <out folder> app,plus [02,06|all] [seed]"` writes one summary per file and variant
   (`TalkVariants`; `app` is the app's own code). Input lines: `[mm:ss] Speaker 1: text`. Full paths. Finished ones are skipped, so a
   stopped run goes on. `app-think` lets Gemma think first.
2. `python scripts/summary-test/judge.py pack <test> <key.json> <packets> app=<out>/app new=<out>/plus` makes packets for a judge, with
   the summaries under random letters. `<test>/true/NN.txt` is what was really said. A judge (Sonnet does) reads `packet-N.md`, writes
   `packet-N.json` and must not open `letters.json`.
3. `judge.py score <key.json> <packets>`: points out of 100, wrong statements, and the serious ones (amount, person, promise).

- Compare only versions that lay side by side before the same judge: judges agree on points (within 3) but not on how many small
  mistakes there are. Take two judges for a decision.
- `judge.py plant` puts false statements into summaries, to test a new judge. Sonnet found 36 of 36.
- Six calls show a direction, 18 decide. The test calls and keys are private: `local-audio/summary-test-2026-12-25/`. The six real
  conversations: `local-audio/summary-results-2026-12-27/`; p2, p3 and p5 are the exam half, still unused for new variants (960).

## Ask on a real test set, and the assistant (decisions 490-499)

    ./gradlew --offline -p tools/summary-bench run "-Porg.gradle.java.installations.paths=C:/path/to/jdk-25" \
      --args="asktest <gemma.litertlm> <embeddinggemma.litertlm> <export.json> <testset.json> <out.jsonl> [app|oracle] [ids]"
    ./gradlew --offline -p tools/summary-bench run "-Porg.gradle.java.installations.paths=C:/path/to/jdk-25" \
      --args="assist <gemma.litertlm> commands|route|gk <cases.json> <out.jsonl> [variant] [ids]"

- `asktest` (`AskTestBench.kt`): today's Ask, end to end: AskRetrieval over the phone's own search vectors (from a
  DB copy, via `scripts/ask-lab/export_db.py`), EmbeddingGemma 2 on the PC for the question (checked: PC and phone
  vectors agree, cosine 0.999), AskPrompt, the real Gemma, NumberCheck and Citations. `oracle` limits retrieval to
  each question's expected notes. Its input and output are private: keep them under `local-audio/`.
- `assist` (`AssistantBench.kt`): commands -> one action with fields (LiteRT-LM's native function calling, or one
  JSON object constrained by `ResponseFormat.json`), routing (notes / general / action) and general-knowledge
  answers. Synthetic cases in `assistant-cases/`. The system text and tools are read once (`prefillPrefaceOnInit`)
  and each case runs on `Conversation.clone()`.
- Scoring: `scripts/ask-lab/` (README there).

## Watcher AI filter (decisions 680-689)

    ./gradlew --offline -p tools/summary-bench run "-Porg.gradle.java.installations.paths=C:/path/to/jdk-25" \
      --args="triage <gemma.litertlm> triage-cases/messages.tsv <out.txt> [all,rules,loose] [owner|-]"

- `TriageBench.kt`: the rules, the rules + addressee check, and Gemma (the app's `app.trace.ai.triage` code) on the
  **synthetic** `triage-cases/messages.tsv`; prints for-you precision/recall and time per message, writes every
  prompt, answer and verdict to `<out.txt>`. Results: `docs/design/watcher-ai-filter.md`.
- Env: `TRIAGE_BATCH` (messages per call), `TRIAGE_CAP` (answer tokens), `TRIAGE_ECHO=1` (the echo format).
