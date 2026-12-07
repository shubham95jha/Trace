# transcript-score: how wrong is a transcript, measured against your own corrections

A small PC program (decision 160). It compares one or more transcripts of the same
stretch of audio with the version you corrected by hand. It reports the word error rate
and lists the most common mistakes.

It compiles the app's own word-alignment and spelling code straight from the source
(`app/.../correction/WordAlign.kt`, `search/LooseRoman.kt`, `speech/.../Romanizer.kt`).
So the PC counts words exactly the way the phone's "Correct" feature compares them.
Standard library only, Java 17, and it builds offline from Gradle's cache.

**Privacy:** the inputs and the report contain family speech. Keep them in `local-audio/`
(gitignored). Only this tool's code is committed.

## Run (Git Bash, repo root; use Windows-style paths `C:/...` in `--args`)

    ./gradlew --offline -q -p tools/transcript-score run --args="<reference> <out.md> <Name>=<file>[@mm:ss-mm:ss][:plain] ..."

- **reference:** your corrections, in any of these forms:
  - **(main way, decision 170)** `reference.md` from `scripts/corrections-export.py`. It holds the lines you
    corrected in Trace dev with long-press → Correct, and the rest as shown. Score `trace-model.md` (and
    `trace-with-fixes.md`) from the same folder against it:

        python scripts/corrections-export.py pull          # phone plugged in; read-only
        python scripts/corrections-export.py list
        python scripts/corrections-export.py export --note <id> --from 00:00 --to 04:36
        D=C:/Users/Shubham/Desktop/second/local-audio/corrections-note<id>
        ./gradlew --offline -q -p tools/transcript-score run --args="$D/reference.md $D/scores.md           Trace=$D/trace-model.md Trace+fixes=$D/trace-with-fixes.md           Google=C:/Users/Shubham/Desktop/second/local-audio/excerpt-cuts/google-full-use-range-0000-0436.txt@00:00-04:36"

  - the JSON from `python scripts/review-sync.py pull out.json`. Only notes tagged `#correct` are read; header
    lines are skipped.
  - a folder of `.txt` notes. Again, only notes tagged `#correct` are read.
  - one `.md` or `.txt` file, such as `local-audio/transcript-excerpt-for-correction.md`.

  Lines look like `[mm:ss] Speaker: text`. A line you split into two, written as `Speaker 1: text` without a time,
  becomes its own turn. Write `[unclear]` where you couldn't tell: nothing there is counted either way.
- **engines:** each one is `Name=file`. Add `@mm:ss-mm:ss` to score only that stretch; the range applies to your
  reference too. Add `:plain` for a transcript with no times, such as Pixel Recorder's export.

Example for the 5 Dec car recording, 00:00–04:36:

    LA=C:/Users/Shubham/Desktop/second/local-audio
    ./gradlew --offline -q -p tools/transcript-score run --args="$LA/review-pull.json $LA/excerpt-scores.md \
      Trace=$LA/transcript-excerpt-baseline.md \
      Google=$LA/excerpt-cuts/google-full-use-range-0000-0436.txt@00:00-04:36 \
      Recorder=$LA/excerpt-cuts/recorder-0225-0436.txt@02:25-04:36:plain"

Pixel Recorder's export has nothing before about 02:25, so it's scored on 02:25–04:36 only.

## What the numbers mean
- **Right:** the same word as yours, ignoring loose spelling: aa/a, ee/i, oo/u, w/v, z/j, ph/f, a final h, ay/e
  ("payment" = "pement"). Devanagari counts the same as its Roman spelling.
- **Near-miss:** one small spelling step away, with the same first and last letter: "seet"/"sheet",
  "phaainal"/"final". These are the mistakes a clean-up step could plausibly fix.
- **Wrong word / Missed / Extra:** a different word, a word of yours the engine didn't write, and a word the engine
  wrote that you didn't say.
- **Word error rate** = (near-misses + wrong + missed + extra) ÷ your words. The last column shows it as if every
  near-miss had been fixed.
- **Speaker labels:** shown for engines that write them (Trace). Turns are matched to yours by start time.
