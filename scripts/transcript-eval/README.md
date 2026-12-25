# transcript-eval: measuring Hindi transcripts against your corrections (decisions 500–509)

PC-only scripts. They replay Conversation mode's Hindi transcription with one change at a time and score each
replay against the lines you corrected in Trace dev. Nothing here touches the phone or the app.

**Privacy:** every output contains family speech. It all goes to `local-audio/transcript-eval/` (gitignored);
only these scripts are in git.

Run everything from the repo root with the speech-test venv (`../speech-test/.venv/Scripts/python.exe` from the
main checkout; it has sherpa-onnx 2.0.3 and numpy). `ffmpeg` must be on PATH for non-WAV audio.

## 1. Build an eval set (`build.py`)

    python scripts/transcript-eval/build.py list  --db local-audio/<a DB backup folder>
    python scripts/transcript-eval/build.py build --db local-audio/<backup> --note <id> --audio <recording> \
        --name <name> [--from mm:ss --to mm:ss]

- `--db` is a backup folder holding `trace.db` (+ `-wal`/`-shm`). The script works on a copy in
  `local-audio/transcript-eval/_db-work/`; the backup is never opened.
- `--audio`: the phone's own WAV is best (identical input). An imported file (m4a…) is decoded with ffmpeg,
  resampled exactly like Trace's importer, and shifted by the few ms that make the phone's voice-detector cuts
  reappear (the car recording: 320 samples).
- `--from/--to`: the stretch you went through line by line (lines you left alone in it count as right). Leave
  them out for a conversation you corrected from start to end.
- `pull-audio --db … --note N --out file.wav` copies a conversation's WAV off the phone with `scripts/devfiles.py`
  (read-only). Only when it's agreed that this session may use the phone.

Writes `audio.wav`, `lines.json`, `reference.md` (the checked stretch), `reference-yours.md` (every line you
corrected, anywhere), `phone.md` (what the phone wrote) and `meta.json`.

**New conversations** (decision 481's true-transcript recordings): once corrected, pull a fresh backup, `list`,
then `build` each with its note id and WAV, and run steps 2–3 with `phone base null-1 null-2 null-3` plus the
variants you want.

## 2. Replay (`replay.py`)

    python -I scripts/transcript-eval/replay.py local-audio/transcript-eval/<name> phone base null-1 null-2 ...
    python -I scripts/transcript-eval/replay.py local-audio/transcript-eval/<name> --list

`base` = today's pipeline as the phone runs it. `null-N` = base on audio with ±1 LSB of noise: tiny,
inaudible changes alter about 5 % of IndicConformer's words, so these show how much WER moves by chance.
Other variants change one thing each (loudness, cutting, decoding, Whisper). Each takes 2–10 min for 42 minutes
of audio; run several at once (4 threads each). `JOBS=2` shares one variant between two processes (0.7 GB each).
`SCORED_ONLY=1` skips the pieces no reference covers: the same scores in under half the time, saved as `<variant>-scored`.

`dn-*` variants clean the whole recording first with a sherpa-onnx denoiser (GTCRN or DPDFNet2) from
`local-models/denoisers-2026-12-16/` (set `TRACE_DENOISERS` to use another folder). The cleaned audio is cached
in `<eval dir>/cache/`. `-asr` variants still cut on the original audio, so only the words can change.

`ctc` variants run the same ONNX model through `ort.py` (a ctypes binding to the onnxruntime.dll that sherpa-onnx
ships) and `ctc.py` (sherpa-onnx's NeMo features in numpy, greedy CTC). That gives each token's probability, which
sherpa-onnx doesn't expose for this model, and decodings it can't do (blank penalty). Its text differs from
sherpa-onnx's on about 4 % of words, the same as ±1 LSB of noise does.

## 3. Score (`score.py`), unsure words (`unsure.py`), Whisper per piece (`pick.py`)

    python scripts/transcript-eval/score.py local-audio/transcript-eval/<name> [variants…]
    python scripts/transcript-eval/unsure.py local-audio/transcript-eval/<name> ctc
    python scripts/transcript-eval/pick.py local-audio/transcript-eval/<name>   # then score.py the pick-* runs

`score.py` calls `tools/transcript-score`'s `align` mode (the app's WordAlign and LooseRoman) and writes
`results.md`. A change is worth proposing for the app only if it lowers WER by at least 1.5 points on the
checked set, beyond the null runs' spread, and doesn't hurt the "yours" set or `speech-test/`.

Read the numbers this way:
- **Compare with `base` and the null runs, not with `phone`.** The reference is the phone's own text with your
  edits, so a word you left alone counts as right only when a variant writes exactly what the phone wrote. Any
  change of audio or cutting therefore scores a little worse than the phone, even one that's no worse.
- **Whisper on the "yours" set is unfair to Whisper:** it gives no word times, so its words are spread evenly over
  a piece and some fall outside your lines. Use the checked set for it.

## Real WER and English words (`realwer.py`)

    python -I scripts/transcript-eval/realwer.py local-audio/transcript-eval/<name> phone base <variant> …

WER on the checked set with "same word, other script or format" counted as right (an English word in Devanagari
where you wrote it in Roman letters, a number as a word against digits; decision 245). The hand-judged pairs come
from `local-audio/breakdown-2026-12-08/same.tsv` plus `<eval dir>/same-extra.tsv` if present; every run is scored
with the same list. With `<eval dir>/english-words.txt` (your English words in the checked stretch, picked by hand),
it also prints how many of them each run got right: the Hinglish measure. Decision 650.

Other engines in `replay.py`: `nemotron` (decision 509) and `qwen3-0.6b` (Qwen3-ASR, decision 650; set
`TRACE_QWEN3` for another folder). Both write their own punctuation, which is dropped.

## 4. Clean speech (`regress.py`)

    python -I scripts/transcript-eval/regress.py null-1 null-2 <variant> …

It transcribes the clean `speech-test/` clips (read-only) with base and each variant, then counts the words that
differ. No clip has a Hindi reference, so a difference isn't by itself an error. Compare against the null runs: a
variant that changes far more words than they do on clean speech needs a person to read its diffs.

## 5. Language model and word boosting (`lm_cache.py`, `lm_decode.py`; decision 780)

    python -I scripts/transcript-eval/lm_cache.py <eval dir> <work dir>/cache/car.npz      # once, 1-2 min
    python -I scripts/transcript-eval/lm_decode.py <work dir> <db copy dir> <car eval dir> beam=16 lm=own,a=0.1,b=5

The first runs the speech model once and keeps its scores; the second tries decoders on them (settings are listed at
the top of the file). `<work dir>` must be under `local-audio/`: it holds family speech. Copy the database (with -wal
and -shm) first. `LM_SETS=car` skips the talk, `LM_PROCS` sets the processes, `LM_FULL=1` decodes the pieces that
aren't scored too (for timing). A language model never sees the conversation it's scored on, except `block` and
`cheat`, which are ceilings.
