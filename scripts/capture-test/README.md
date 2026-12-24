# Capture test: does what you capture come back? (decisions 710-719)

Results and the weaknesses found: `docs/design/capture-test.md`.

A synthetic but realistic set of captures, about 100 questions over it, and a harness that runs the app's own
search and Ask code on the PC (in `tools/summary-bench`, like `scripts/ask-lab`). Nothing here is real user data.

| File | What it is |
|---|---|
| `captures.json` | 48 notes and 11 Tasks rows, which make 59 captures: typed notes with titles, notes with several images (their text as OCR'd), screenshots, Hinglish voice notes, conversations with speaker names and summaries, checklists, tasks with due days, and reminders. "Now" is 23 Dec 2026, 09:00 IST. |
| `questions.json` | 102 questions. Each one has: the capture(s) holding the answer; the key facts the answer must contain; the words you would type in the search box; and a type. The types are keyword, meaning-en/roman/deva (the question in a different language or wording than the note), title-only, image-only, who, tasks, reminder, checklist, date, sum and count. |
| `distractors.py` | `--grow N` everyday filler notes (walks, meals, films, chats). They share words and people with the answers but hold none of them, so search is measured with a year's worth of clutter too. |
| `build.py` | captures + questions → `export.json` (asktest's format, plus titles and tasks), `testset.json`, `keys.json`. |
| `score.py` | Search and Ask tables per capture kind and per question type; `--detail` lists every question. |
| `labels-grown.json` | Hand grades where the key-fact check misjudged an Ask answer (each one has a reason). |
| `labels-fixes.json` | The same for the runs after the three fixes (decisions 730-739). |
| `heldout.json` | 16 questions in other words, written after the fixes and not used to tune them (decision 738). |
| `heldout-2.json` | 12 more, written before the results of decisions 740-745 were known and scored once at the end. |
| `followups.json` | 20 short follow-ups ("and tomorrow?"), each with the question and answer before it in `after`; 8 are held out (decision 898). Run it as the test set of `asktest`; `ASK_FOLLOW=0` asks them on their own. |

To measure a change in about a minute, set `ASK_REUSE` to the earlier `ask-app.jsonl` files, comma-separated: a
question whose prompt didn't change keeps its earlier answer (decisions 739, 744; `ask-lab/README.md` has the details). `ASK_TASK_SOURCE=0` leaves out the tasks
source.

## Run (Git Bash, repo root)

    JDK=C:/Users/Shubham/.gradle/jdks/eclipse_adoptium-25-amd64-windows.2
    M=C:/Users/Shubham/Desktop/second/local-models
    R=C:/Users/Shubham/Desktop/second/local-audio/capture-test-2026-12-23/grown   # synthetic, but kept with the runs
    python scripts/capture-test/build.py $R --grow 150         # leave out --grow for the bare 48 notes
    B="./gradlew --offline -q -p tools/summary-bench run -Porg.gradle.java.installations.paths=$JDK"
    $B --args="captureindex $M/embeddinggemma-2-text-270m.litertlm $R/export.json"                          # ~20 s
    $B --args="capturesearch $M/embeddinggemma-2-text-270m.litertlm $R/export.json $R/testset.json $R/search.jsonl"  # ~20 s
    $B --args="asktest $M/gemma-4-E2B-it.litertlm $M/embeddinggemma-2-text-270m.litertlm $R/export.json $R/testset.json $R/ask-app.jsonl app"  # ~20 min
    python scripts/capture-test/score.py $R --ask ask-app.jsonl --labels scripts/capture-test/labels-grown.json --detail

Paths in `--args` must be `C:/…`, not `/c/…`: Git Bash doesn't convert paths inside one quoted argument.

What runs is the app's code:
- **Indexing:** `Chunker` over `searchableText` (text, title, image text, summary).
- **Search:** `KeywordSearch.words`, `LooseRoman`, `AskRetrieval.keywordRanking`, the `VectorIndex` with the short-chunk bar, `Rrf` and `SearchTiers`. NoteMatcher's and HybridSearch's few lines are repeated in `CaptureTestBench.kt`, because those two use Android classes.
- **Ask:** everything `asktest` already runs, now with titles and the Tasks table, as on the phone.

## Your own 👎 ratings (private, never committed)

    L=C:/Users/Shubham/Desktop/second/local-audio
    python scripts/ask-lab/feedback_to_testset.py $L/capture-test-2026-12-23/feedback-testset.json $L/feedback/*/feedback.jsonl
    python scripts/ask-lab/export_db.py <copy of the newest trace-dev-db-backup-*> $L/capture-test-2026-12-23/real/export.json
    $B --args="asktest … $L/capture-test-2026-12-23/real/export.json $L/capture-test-2026-12-23/feedback-testset.json …/feedback-app.jsonl app"
