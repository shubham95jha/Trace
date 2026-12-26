# public-hindi: a fair Hindi test, and teaching the speech model (decisions 940-954)

Public recordings with human transcripts (IndicVoices by AI4Bharat, CC BY 4.0) used for two things: a test that doesn't hang
on one car recording, and training material for Trace's own speech model. **The bars are in Decision 940. Read them first.**

**Rules**
- Downloads only with the user's yes. Data goes to `local-audio/public-hindi/`, models to `local-models/`: never committed.
- Archives are untrusted: `fetch.py` reads only `.wav` and `.json` members under names of its own and runs nothing.
- The user's corrected lines are the exam. `train.py` refuses audio from `local-audio/transcript-eval`.
- The locked half is scored twice at most: today's model and the final candidate.

| File | Does |
|---|---|
| `fetch.py` | streams an archive, keeps the wanted kinds of speech, stops when it has enough, reconnects |
| `harder.py` | echo, noise, a quiet voice, a second voice; the same for the same recording every time |
| `evaluate.py` | `run`: cut and recognise like the app, keep the scores; `score`: try decoders, errors by cause |
| `onnx_read.py`, `weights.py` | read the app's model without the onnx package; write a trained one back in the same format |
| `pieces.py` | Hindi text to the model's word pieces |
| `model.py` | the network in PyTorch, and the proof that it equals the ONNX file |
| `times.py` | when each word of a call was said, found with today's model; for `mixed.py` and for scoring whole calls |
| `mixed.py` | training pieces with both people of a conversation in them, made-up ones, and noises without words |
| `noises.py` | how many words a model writes into 60 held-out noises without speech |
| `train.py` | training that goes on after a stop, and `export` |
| `rnnt.py`, `rnnt.sh` | the model's second decoder: out of the .nemo file into sherpa-onnx's format; its whole test (950) |
| `probe.py` | how sherpa-onnx prepares the sound, measured; run it after an upgrade (951) |
| `night.sh` | the long run with its fixed recipe (953); goes on after a stop |
| `judge.sh` | finish a run, export it, score it; `OWN=0` leaves the user's lines out while recipes are compared (948) |
| `paired.py`, `kinds.py` | is a gain more than chance, speaker by speaker; the kinds of mistakes |
| `join.py` | joins two decoders' texts by certainty, and chooses the floors for it (954) |
| `sides.py` | whom other recognisers side with where two models disagree: the user's lines lean towards today's model (949) |
| `blind.py` | a page to listen and choose between two models without knowing which is whose, and the count of the answers (978) |

Commands are at the top of each file. All but `model.py`, `train.py` and `rnnt.py export` run with `speech-test/.venv/Scripts/python.exe -I`;
those need PyTorch in an environment of their own.

**Memory:** `evaluate.py run` takes about 0.7 GB. Look at the free memory first, then split with `part=1/2` and `part=2/2`.

Order: `fetch.py look` one archive, write the manifest, `fetch.py keep`, `evaluate.py run` and `score`, `model.py` (proof),
then `train.py` on 1-2 hours, then the long run, `export`, and `evaluate.py run … model=<folder>`.
