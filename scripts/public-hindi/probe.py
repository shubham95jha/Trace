"""How does sherpa-onnx prepare the sound for a NeMo model? Measured, not read (decision 951). Worth a run after every sherpa-onnx upgrade.

    python -I scripts/public-hindi/probe.py <empty folder to work in> <audio file> [...]

sherpa-onnx never shows its sound features. So this builds tiny made-up models that give them away, one pitch band at a time:
CTC: the frame's token is the feature's value, rounded to 0.004; RNNT: the token's score is a formula of the value.
Then it compares them with every way of computing them ourselves. The best line should be far ahead and close to 0.
"""
import itertools
import shutil
import sys
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent / "transcript-eval")]
import ctc  # noqa: E402
from rnnt import COUNT, constant, joiner, decoder, model, node, sherpa, value  # noqa: E402

BANDS, LEVELS, META = (0, 10, 40, 70, 79), 2001, dict(normalize_type="per_feature", subsampling_factor=4)


def heard(r, x):
    s = r.create_stream()
    s.accept_waveform(ctc.SR, x)
    r.decode_stream(s)
    return s.result


def by_ctc(d, band, x):
    import sherpa_onnx
    c = np.linspace(-4, 4, LEVELS).astype(np.float32)
    w = np.zeros((LEVELS + 1, 80, 4), np.float32)
    w[:LEVELS, band, 0] = 2 * c  # the largest of 2cx - c² is the level nearest to x
    g = constant("w", w) + constant("b", np.append(-c * c, np.float32(-1e4))) + node("Conv", ["audio_signal", "w", "b"], ["z"], strides=[4], kernel_shape=[4])
    g += node("Transpose", ["z"], ["logprobs"], perm=[0, 2, 1])
    g += value(11, "audio_signal", 1, ["B", 80, "T"]) + value(11, "length", 7, ["B"]) + value(12, "logprobs", 1, ["B", "F", LEVELS + 1])
    (d / "model.onnx").write_bytes(model(g, dict(META, vocab_size=LEVELS, model_type="EncDecCTCModelBPE").items()))
    (d / "tokens.txt").write_text("".join(f"t{i} {i}\n" for i in range(LEVELS)) + f"<blk> {LEVELS}\n")
    r = heard(sherpa_onnx.OfflineRecognizer.from_nemo_ctc(model=str(d / "model.onnx"), tokens=str(d / "tokens.txt"), num_threads=2), x)
    return [(round(t / 0.04), float(c[int(k.strip()[1:])])) for t, k in zip(r.timestamps, r.tokens) if k.strip() not in ("t0", f"t{LEVELS - 1}")]


def by_rnnt(d, band, x):
    w = np.zeros((512, 80, 4), np.float32)
    w[0, band, 0] = 1
    g = constant("w", w) + constant("at", np.array([2], np.int64)) + node("Conv", ["audio_signal", "w"], ["encoded"], strides=[4], kernel_shape=[4])
    g += node("Shape", ["encoded"], ["shape"]) + node("Gather", ["shape", "at"], ["encoded_len"], axis=0)
    g += value(11, "audio_signal", 1, ["B", 80, "T"]) + value(11, "length", 7, ["B"]) + value(12, "encoded", 1, ["B", 512, "F"]) + value(12, "encoded_len", 7, ["B"])
    meta = dict(META, vocab_size=COUNT, pred_rnn_layers=1, pred_hidden=8, model_type="EncDecRNNTBPEModel", url="")
    (d / "encoder.int8.onnx").write_bytes(model(g, meta.items()))
    z = lambda *shape: np.zeros(shape, np.float32)
    (d / "decoder.onnx").write_bytes(decoder(dict(embed=z(COUNT + 1, 8), lstm=[[z(32, 8), z(32, 8), z(32), z(32)]])))
    enc, out = (z(8, 512), z(8)), (z(COUNT + 1, 8), np.full(COUNT + 1, -1e4, np.float32))
    enc[0][0, 0], enc[1][0], out[0][5, 0], out[1][5], out[1][COUNT] = 1, 4, 1, 0, 0  # piece 5 scores value + 4, the blank 0
    (d / "joiner.onnx").write_bytes(joiner(dict(enc=enc, pred=(z(8, 8), z(8)), out=out, activation="Relu")))
    (d / "tokens.txt").write_text("".join(f"t{i} {i}\n" for i in range(COUNT)) + f"<blk> {COUNT}\n")
    r = heard(sherpa(d, 2), x)
    return [(round(t / 0.04), float(-np.log(np.expm1(-p)) - 4)) for t, p in zip(r.timestamps, r.ys_log_probs) if -5 < p < -1e-3]


def main():
    from harder import load
    d, xs = Path(sys.argv[1]), [load(p)[:10 * ctc.SR] for p in sys.argv[2:]]
    ways = {(top, w, guard): (ctc._mel_banks(top), {"hann": ctc.WINDOW, "povey": ctc.AS_RNNT[0]}[w], guard)
            for top, w, guard in itertools.product((7600.0, 8000.0), ("hann", "povey"), ("added", "floor"))}
    for name, ask in (("CTC", by_ctc), ("RNNT", by_rnnt)):
        off = {k: [] for k in ways}
        for x, band in itertools.product(xs, BANDS):
            shutil.rmtree(d, ignore_errors=True)
            d.mkdir(parents=True)
            got = ask(d, band, x)
            for k, (mel, window, guard) in ways.items():
                f = np.exp(ctc.fbank(x, (window, mel))) - ctc.GUARD
                n = ctc.normalize(np.log(f + ctc.GUARD) if guard == "added" else np.log(np.maximum(f, np.finfo(np.float32).eps)))
                off[k] += [abs(n[t * 4, band] - v) for t, v in got if t * 4 < len(n)]
        print(f"{name}: {len(off[next(iter(ways))])} values; how far off on average (largest)")
        for k, v in sorted(off.items(), key=lambda kv: np.mean(kv[1]))[:3]:
            print(f"   {np.mean(v):.4f} ({max(v):.3f})  window {k[1]}, up to {k[0]:.0f} Hz, 2^-24 {k[2]}")
    shutil.rmtree(d, ignore_errors=True)


if __name__ == "__main__":
    main()
