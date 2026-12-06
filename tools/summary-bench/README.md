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
