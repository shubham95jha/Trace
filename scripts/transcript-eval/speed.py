#!/usr/bin/env python3
"""Fair speed/memory check for "unsure words" (decisions 540-549): the same 265 pieces through sherpa-onnx's
IndicConformer recogniser, or through ONNX Runtime directly (the app's planned own path), one process each.

  python -I scripts/transcript-eval/speed.py <eval dir> sherpa|ort

Prints total seconds (features, model run and decoding apart for "ort"), words, and peak process memory.
"""
import json
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import replay  # noqa: E402
from build import read_wav  # noqa: E402


def main():
    eval_dir, mode = Path(sys.argv[1]), sys.argv[2]
    audio = read_wav(eval_dir / "audio.wav")
    pieces = json.loads((eval_dir / "runs" / "base" / "pieces.json").read_text(encoding="utf-8"))["pieces"]
    cuts = [audio[int(p["start"] * replay.SR):int(p["end"] * replay.SR)] for p in pieces]
    t = {"features": 0.0, "model": 0.0, "decode": 0.0}
    words = 0
    t_load = time.time()
    if mode == "sherpa":
        rec = replay.Sherpa()
        t_load = time.time() - t_load
        t0 = time.time()
        for c in cuts:
            words += len(rec.words(c))
        t["model"] = time.time() - t0
    else:
        import ctc
        m = ctc.Model(replay.IC, replay.THREADS)
        t_load = time.time() - t_load
        for c in cuts:
            a = time.time()
            feats = ctc.normalize(ctc.fbank(c))
            b = time.time()
            if len(feats) >= 9:
                lp = m.session.run({"audio_signal": feats.T[None].copy(), "length": __import__("numpy").array([len(feats)], "int64")})["logprobs"][0]
            else:
                lp = __import__("numpy").zeros((0, len(m.vocab)), "float32")
            d = time.time()
            words += len(m.words(m.greedy(lp)))
            e = time.time()
            t["features"] += b - a
            t["model"] += d - b
            t["decode"] += e - d
    print(f"{mode}: {len(cuts)} pieces, {words} words, load {t_load:.1f} s, "
          + ", ".join(f"{k} {v:.1f} s" for k, v in t.items()) + f", peak memory {replay.peak_mb()} MB", flush=True)


if __name__ == "__main__":
    main()
