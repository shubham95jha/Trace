# Map: measuring on the PC

Trace's rule: **measure before building, and write the bar down before seeing the result.** The benches compile the app's own
Kotlin, so a PC result mostly holds for the phone. Not speed and memory, and not always Gemma: the PC runs it on the
processor, the phone on its GPU, where half precision garbled numbers (805). `:ai-bench` can replay a run's saved prompts
on the phone (`Bench.prompts`).

## Before you run one
- Real notes, recordings and everything made from them stay in `C:/Users/Shubham/Desktop/second/local-audio/`, in the main
  checkout, not in your worktree. Report numbers, never note text. The models are next to it, in `local-models/`.
- These builds need JDK 25: `-Porg.gradle.java.installations.paths=C:/Users/Shubham/.gradle/jdks/eclipse_adoptium-25-amd64-windows.2`
- Paths inside `--args` must be `C:/…`. Git Bash doesn't convert `/c/…` inside a quoted argument.
- Gemma on the CPU takes 7–12 s per question. Run in the background, output to a file. Other sessions share this PC.

| Measures | Tool | Full commands |
|---|---|---|
| Ask on 102 made-up questions, and search | `tools/summary-bench` modes `captureindex`, `capturesearch`, `asktest` | `scripts/capture-test/README.md` |
| Ask on the user's 45 real questions (private) | `asktest` | `scripts/ask-lab/README.md` |
| Commands, routing, general knowledge | `assist` | `scripts/ask-lab/README.md` |
| Summaries, suggested reminders, digest | no mode name, `todos`, `digest` | `tools/summary-bench/README.md` |
| Summaries against an answer key, blind judge | mode `talks`, `scripts/summary-test/judge.py` | `tools/summary-bench/README.md` |
| A picture's text in the chat, 27 questions | `chatimage` | `ChatImageBench.kt` |
| Watcher AI filter, 165 made-up messages | `triage` | `tools/summary-bench/README.md` |
| Hindi transcript against corrections | `scripts/transcript-eval` (`replay.py`, `score.py`) | its `README.md` |
| Microphone settings, PC speaker to phone | `scripts/mic-test.py` (870–873) | its first lines; try `rehearse` without a phone |
| 36 whole Hindi calls: words, speakers, and later their summaries | `scripts/summary-test/transcribe.py`, `twice.py` (974) | its first lines |
| Other ways to cut a recording, on those calls | `scripts/summary-test/cuts.py` | its first lines |
| Word error rate of any transcript | `tools/transcript-score` | its `README.md` |
| Speaker labels and voiceprint models | `scripts/voiceprint-bakeoff` | its `README.md` |
| Speed and memory on the phone | `:ai-bench` (`app.trace.aibench`), made-up notes only | `docs/PHONE.md` first |

## Ask: the usual loop
| Set | Notes | Questions | Baseline |
|---|---|---|---|
| 102 made-up | `capture-test-2026-12-23/grown/export.json` | `testset.json` next to it | `z-cap.jsonl` |
| 16 and 12 held-out | the same | `scripts/capture-test/heldout.json`, `heldout-2.json` | `z-h.jsonl`, `ho-syn-after.jsonl` |
| 45 real | `memory-cards-2026-12-22/export.json` | `ask-testset-2026-12/testset.json` | `z-real.jsonl` |

Baselines are in `ask-real-misses-2026-12-24/`, made with the code of 740–745.

1. `ASK_REUSE=<baseline>` asks Gemma only the questions whose prompt or instruction changed: minutes instead of 20 (744).
2. To try a few questions, add their ids at the end: `asktest … app c009,c010`.
3. Compare per question, not only the total: which became right, which became wrong. `score.py` grades the 102 (newest
   labels: `labels-fixes.json`); grade the other two sets by hand.
4. The made-up set was used to tune the rules, so it flatters. Don't tune on the held-out or real questions.
5. Same input gives the same answer, so any difference comes from your change.

## Transcripts
- `replay.py <eval folder> base null-1 null-2 <variant>`, then `score.py`. Uses the main checkout's
  `speech-test/.venv/Scripts/python.exe`.
- Chance alone moves the word error rate by about ±0.7. The bar: at least 1.5 points better, beyond the null runs, and no
  worse on the "yours" set.
- Compare with `base`, not with `phone`: the reference text started as the phone's own text, which flatters it.

## Dead ends, so nobody measures them again
| Idea | Result | Decision |
|---|---|---|
| Gemma 4 E4B for Ask | same score, 2–3x slower | 499, 528 |
| Memory cards written ahead | no gain, 16 % of cards wrong | 590–592 |
| Other piece picking for Ask | each fixes one answer and breaks another | 530 |
| Gemma looking at bills | 23 against 27 of 27 with read text | 373–374 |
| Better summary prompts, Gemma thinking or checking itself, E4B | more points with E4B, as many serious mistakes | 955–957 |
| Open loops from conversations | missed the bar | 470–471, 481 |
| Four other voiceprint models | worse or slower | 360 |
| Five other Hindi models, noise removal, Gemma clean-up | all worse | table in `docs/map/transcripts.md` |
| Google's on-device recogniser | 54–55 % wrong words against 31–33 % | 75–79 |

## Adding a bench
A new mode in `tools/summary-bench` that calls the `:ai` code directly. Made-up cases go in git, real ones in `local-audio/`.
Write the bar in the decision before the run.
