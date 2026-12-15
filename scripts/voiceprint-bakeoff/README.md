# Voiceprint model bake-off (decisions 360-365)

PC replay of Trace's conversation speaker labelling with any sherpa-onnx speaker-embedding model.
Run with the `speech-test/.venv` Python (it has `sherpa_onnx`). Inputs and outputs live in the private
`local-audio/voiceprint-2026-12-10/` folder; nothing here reads or writes the repo.

- `extract.py MODEL.onnx AUDIO OUT.pkl THREADS TH1,TH2 [ENROLL.wav ...]`: per diarization threshold, runs
  the phone's per-window steps (diarization, window voiceprints, VAD pieces, speaker-change cut) and saves them,
  with speed, peak memory and enrolment voiceprints.
- `label.py`: Python port of `SpeakerLabels.link` / "Me" / `foldMinor`, used by the scorers.
- `make_ref.py`: fixed "who spoke when" reference segments (from CAM++ labels and the phone's labels).
- `sep.py OUT.json MODEL=tag`: threshold-free separation test (AUC, equal-error rate, centroid similarity).
- `report.py OUT.md tags...`: speaker counts per model at today's thresholds, plus a re-fit on one recording
  (`FIT=brothers`) tested on the rest.
- `runshort.sh TAG MODEL THS`: `extract.py` over the four short recordings.
- `person_match.py [--min-secs=N] OUT_DIR ENGLISH_AUDIO FIVE_CLIPS...`: threshold for "Sounds like <person>?" (people
  pages): phone-rule per-conversation CAM++ voiceprints and person centroids, same- vs different-person scores,
  T x margin tables (pair trials and gallery simulations), family recording also split into halves and windows.
