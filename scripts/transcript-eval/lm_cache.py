#!/usr/bin/env python3
"""Runs IndicConformer once over an eval's audio and keeps the best tokens of every frame (decisions 780-).

  python -I scripts/transcript-eval/lm_cache.py <eval dir> <out.npz> [--pre lsb:1]

Same voice-detector cuts and the same model as replay.py's `ctc` variant. Every decoder variant in lm_decode.py
then reads this file instead of running the model again, so it takes seconds. The output is private (family speech).
"""
import sys
import time
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ctc  # noqa: E402
import replay  # noqa: E402
from build import read_wav  # noqa: E402

TOP = 24  # tokens kept per frame (the blank is always kept too)


def main():
    eval_dir, out = Path(sys.argv[1]), Path(sys.argv[2])
    pre = sys.argv[sys.argv.index("--pre") + 1] if "--pre" in sys.argv else None
    audio = replay.preprocess(read_wav(eval_dir / "audio.wav"), pre)
    pieces = replay.vad_pieces(audio, replay.PHONE_VAD)
    model = ctc.Model(replay.IC, replay.THREADS)
    ids, lps, blanks, sizes, t_model = [], [], [], [], 0.0
    for s, e in pieces:
        x = audio[int(s * replay.SR):int(e * replay.SR)]
        t = time.perf_counter()
        lp = model.logprobs(x)
        t_model += time.perf_counter() - t
        top = np.argsort(-lp, axis=1)[:, :TOP] if len(lp) else np.zeros((0, TOP), int)
        ids.append(top.astype(np.int32))
        lps.append(np.take_along_axis(lp, top, 1).astype(np.float32) if len(lp) else np.zeros((0, TOP), np.float32))
        blanks.append(lp[:, model.blank].astype(np.float32) if len(lp) else np.zeros(0, np.float32))
        sizes.append(len(lp))
    np.savez(out, pieces=np.array(pieces), sizes=np.array(sizes), ids=np.concatenate(ids), lps=np.concatenate(lps),
             blank=np.concatenate(blanks), model_seconds=t_model)
    print(f"{len(pieces)} pieces, {sum(sizes)} frames, model {t_model:.1f} s")


if __name__ == "__main__":
    main()
