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
- `note`: "Ask this note" (decision 236) on one note, built as the app builds it (`AskRetrieval.selectInNote`,
  without search vectors). Needs `ASK_NOTE_FILE` (the note's text) and optionally `ASK_SUMMARY_FILE` and `ASK_KIND`
  (default `conversation`). Keep those files outside the repo and delete them afterwards: real notes are private.

Environment variables:
- `ASK_Q` / `ASK_NOTE`: change the question or note.
- `ASK_BACKEND=gpu`: try the GPU. On Windows this needs `dxcompiler.dll`, which this PC doesn't have.
