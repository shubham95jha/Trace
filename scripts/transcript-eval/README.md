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
- `pull-audio --db … --note N --out file.wav` copies a conversation's WAV off the phone with `adb run-as cat`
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
of audio; run several at once (4 threads each).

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
