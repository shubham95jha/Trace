# ask-lab: measuring Ask and the assistant on the PC (decisions 490-499)

Design: `docs/design/assistant.md`. The model runs in `tools/summary-bench` (modes `asktest` and `assist`);
these scripts prepare its input and score its output. Standard-library Python only.

| File | What it does |
|---|---|
| `cards_input.py` | The same DB copy -> the text the `cards` bench turns into memory cards: every typed note's lines, and only the lines of conversation 126 (or `--conversations`) corrected by hand (decisions 590-592). |
| `export_db.py` | A COPY of Trace dev's `trace.db` + `vectors.db` -> one JSON file for `asktest` (opened read-only). |
| `score_ask.py` | `table`: each Ask answer next to its expected answer and notes; `counts`: graded misses by cause. |
| `score_assistant.py` | Commands (right action / fields / dates), routing (vs a no-model keyword router), general knowledge. |
| `when.py` | Dates, times and repeats read from a command by rules (decision 494); scores them on the commands, and Gemma's commands with these dates. |
| `../capture-test/` | The capture test (decisions 710-719): a synthetic set of every capture kind, 102 questions, search + Ask per kind. Its own README. |
| `feedback_to_testset.py` | Your 👎 ratings with a right answer (pulled by `review-sync.py`) -> new questions in the test-set format, each with its own `now` (decision 585). |
| `when-heldout.json` | 32 date phrases written after the rules, to check them on wording they weren't built from. |
| `test_score_assistant.py`, `test_when.py`, `test_feedback_to_testset.py` | Unit tests: `python -m unittest discover -s scripts/ask-lab` |

Private data stays in `local-audio/ask-testset-2026-12/` (gitignored): the DB copy, its export, the 45-question
test set (`testset.json`), routing messages, every model output and the graded labels. Only synthetic cases are
in git (`tools/summary-bench/assistant-cases/`).

## Run (Git Bash, repo root)

    JDK=C:/Users/Shubham/.gradle/jdks/eclipse_adoptium-25-amd64-windows.2
    M=C:/Users/Shubham/Desktop/second/local-models
    P=C:/Users/Shubham/Desktop/second/local-audio/ask-testset-2026-12
    python scripts/ask-lab/export_db.py $P/db-copy $P/export.json
    ./gradlew --offline -q -p tools/summary-bench run "-Porg.gradle.java.installations.paths=$JDK" \
      --args="asktest $M/gemma-4-E2B-it.litertlm $M/embeddinggemma-2-text-270m.litertlm $P/export.json $P/testset.json $P/baseline-app.jsonl app"
    python scripts/ask-lab/score_ask.py table $P/testset.json $P/baseline-app.jsonl $P/labels.json > $P/review-app.md
    python scripts/ask-lab/score_ask.py counts $P/testset.json $P/labels.json

    ./gradlew --offline -q -p tools/summary-bench run "-Porg.gradle.java.installations.paths=$JDK" \
      --args="assist $M/gemma-4-E2B-it.litertlm commands tools/summary-bench/assistant-cases/commands.json $P/cmd-native.jsonl native"
    python scripts/ask-lab/score_assistant.py commands tools/summary-bench/assistant-cases/commands.json $P/cmd-*.jsonl --detail
    (cd scripts/ask-lab && python when.py ../../tools/summary-bench/assistant-cases/commands.json $P/cmd-native.jsonl)

`asktest` variants: `app` (today's Ask) and `oracle` (retrieval limited to the expected notes, like "Ask about
these"). `assist commands` variants: `native`, `native-cal`, `json-cal`, `prompt-cal`; `route`: `plain` or
`regex`; `gk`: `plain`. On this PC's CPU a question takes 7-12 s with E2B (40-60 s for the first ones; more when other sessions load the PC), about 3 times that with E4B, and a command about 2-3 s.

Gemma 4 E4B: the same `asktest` line with `$M/gemma-4-E4B-2026-12-16/gemma-4-E4B-it.litertlm` as the first path
(decision 499). Running a variant twice on the same input gives identical answers, so a re-run checks a change.

`asktest` also reads `ASK_TASKS=0` (task questions go to Gemma as before decision 560), `ASK_SELECT` (bench-only piece selection, e.g. `nosum,global`; see `BenchSelect` in
`AskTestBench.kt`), `ASK_MAX_SOURCES` and `ASK_BUDGET`; the variants `retrieve` / `retrieve-oracle` skip Gemma
and only record the sources, for `score_ask.py retrieval`.

- `ASK_REUSE=<files>` keeps an earlier answer when the instruction and the prompt are both the same. A record that
  doesn't hold its prompt is never reused. `ASK_REUSE_SYSTEM=old` accepts records without the instruction: only when you
  know it hasn't changed (decision 744).
- `ASK_PEOPLE=Papa,Mummy` sets the app's People list, which the export doesn't hold (decision 743).
- `INDEX_MISSING=1` with `captureindex` embeds only the notes that have no vectors yet and keeps the phone's.

Memory cards (roadmap 2.1, decisions 590-592; measured, not built):

    python scripts/ask-lab/cards_input.py $P/db-copy $P/cards-input.json
    ./gradlew --offline -q -p tools/summary-bench run "-Porg.gradle.java.installations.paths=$JDK" \
      --args="cards $M/gemma-4-E2B-it.litertlm $P/cards-input.json $P/cards.jsonl"
    ASK_CARDS=$P/cards.jsonl ASK_CARDS_MODE=add ./gradlew ... --args="asktest ... app"   # (b) cards of the retrieved notes added
    ASK_CARDS=$P/cards.jsonl ASK_CARDS_MODE=first ./gradlew ... --args="asktest ... app" # (c) best cards first, notes in the rest

`CARDS_PIECE_TOKENS` (default 400) sets how many tokens of a note go into one card prompt.
