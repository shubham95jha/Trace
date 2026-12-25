"""The second decoder (RNNT) of AI4Bharat's Hindi model, in the format sherpa-onnx loads, without export tools (decision 950).

Today's file has the encoder and the simple decoder (CTC). The RNNT decoder also looks at the word pieces it has already
written. sherpa-onnx wants it as four files in one folder:
  encoder.int8.onnx  today's file with its last layer cut off (or with the .nemo file's encoder written in first)
  decoder.onnx       reads the last piece: a table and an LSTM
  joiner.onnx        encoder frame + decoder state -> a score for each of the 256 Hindi pieces and the blank
  tokens.txt         the 256 Hindi pieces and <blk>
  bpe.vocab          the same pieces in the order they are joined, so that sherpa-onnx can spell the words it should lean towards
Decoder and joiner stay in float32: about 17 MB together.

    <train-env python>  -I scripts/public-hindi/rnnt.py export <file.nemo> <out folder> [feed=global|local] [encoder=today|nemo]
    <train-env python>  -I scripts/public-hindi/rnnt.py fake <out folder>       made-up decoder numbers, to test the format
    <speech-test python> -I scripts/public-hindi/rnnt.py check <folder> <audio> [...]   our decoding against sherpa-onnx's, and the time

    <speech-test python> -I scripts/public-hindi/rnnt.py lean <folder> <words.txt> <audio>   loads the leaning, counts the words

feed: the model was trained on 22 languages with 256 pieces each. Which number of a written piece goes back into the decoder
isn't clear from its source code: its place among all 5,632 (global) or among the 256 of its language (local). Try both on a
few recordings; the wrong one gives far more errors. Measured: local is right (954).
"""
import re
import sys
import time
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent / "transcript-eval")]
from onnx_read import Onnx, spans  # noqa: E402
from pieces import CLASSES, COUNT, FIRST  # noqa: E402
from weights import Weights, _field, _varint, from_nemo, write  # noqa: E402

ROOT = next(p for p in HERE.parents if (p / "speech-test" / "models").exists())
TODAY = ROOT / "speech-test" / "models" / "indicconformer-hi"
ENCODED, HEAD = "/Transpose_2_output_0", ("Conv", "Transpose", "LogSoftmax", "Add")  # (1, 512, frames); the four nodes after it
MAX_PER_FRAME = 10  # sherpa-onnx's own limit


# ---------- a tiny ONNX writer ----------

def _int(no, v):
    return _varint(no << 3) + _varint(v & (1 << 64) - 1)


def node(op, ins, outs, **attrs):
    out = b"".join(_field(1, i.encode()) for i in ins) + b"".join(_field(2, o.encode()) for o in outs) + _field(3, outs[0].encode()) + _field(4, op.encode())
    for k, v in attrs.items():
        if isinstance(v, int):
            body = _int(3, v) + _int(20, 2)
        else:
            body = b"".join(_int(8, x) for x in v) + _int(20, 7)
        out += _field(5, _field(1, k.encode()) + body)
    return _field(1, out)


def constant(name, a):
    a = np.ascontiguousarray(a)
    kind = {"float32": 1, "int64": 7}[a.dtype.name]
    return _field(5, b"".join(_int(1, d) for d in a.shape) + _int(2, kind) + _field(8, name.encode()) + _field(9, a.tobytes()))


def value(no, name, kind, dims):
    """kind: 1 float32, 6 int32, 7 int64. A dimension given as a word may have any size."""
    shape = b"".join(_field(1, _int(1, d) if isinstance(d, int) else _field(2, d.encode())) for d in dims)
    return _field(no, _field(1, name.encode()) + _field(2, _field(1, _int(1, kind) + _field(2, shape))))


def model(graph, meta=()):
    return (_int(1, 8) + _field(2, b"trace") + _field(7, _field(2, b"rnnt") + graph) + _field(8, _field(1, b"") + _int(2, 16))
            + b"".join(_field(14, _field(1, k.encode()) + _field(2, str(v).encode())) for k, v in meta))


# ---------- the three networks ----------

def lstm(k, first, last, w_ih, w_hh, b_ih, b_hh, hidden):
    """One LSTM layer. PyTorch keeps its gates as input, forget, cell, output; ONNX wants input, output, forget, cell."""
    turn = lambda a: np.concatenate([np.split(a, 4)[i] for i in (0, 3, 1, 2)])[None].astype(np.float32)
    return (constant(f"W{k}", turn(w_ih)) + constant(f"R{k}", turn(w_hh)) + constant(f"B{k}", np.concatenate([turn(b_ih), turn(b_hh)], 1))
            + node("LSTM", [first, f"W{k}", f"R{k}", f"B{k}", "", f"h{k}", f"c{k}"], [f"y{k}", f"nh{k}", f"nc{k}"], hidden_size=hidden)
            + node("Squeeze", [f"y{k}", "one"], [last]))


def decoder(p):
    L, H = len(p["lstm"]), p["embed"].shape[1]
    pick = lambda src, dst: b"".join(node("Gather", [src, f"at{k}"], [f"{dst}{k}"], axis=0) for k in range(L))
    g = constant("one", np.array([1], np.int64)) + constant("embed", p["embed"]) + b"".join(constant(f"at{k}", np.array([k], np.int64)) for k in range(L))
    g += node("Gather", ["embed", "targets"], ["e"], axis=0) + node("Transpose", ["e"], ["x0"], perm=[1, 0, 2])
    g += pick("states.1", "h") + pick("states.2", "c")
    for k, (a, b, c, d) in enumerate(p["lstm"]):
        g += lstm(k, f"x{k}", f"x{k + 1}", a, b, c, d, H)
    g += node("Transpose", [f"x{L}"], ["outputs"], perm=[1, 2, 0]) + node("Identity", ["target_length"], ["prednet_lengths"])
    g += node("Concat", [f"nh{k}" for k in range(L)], ["states"], axis=0) + node("Concat", [f"nc{k}" for k in range(L)], ["states2"], axis=0)
    g += value(11, "targets", 6, ["B", "U"]) + value(11, "target_length", 6, ["B"]) + value(11, "states.1", 1, [L, "B", H]) + value(11, "states.2", 1, [L, "B", H])
    g += value(12, "outputs", 1, ["B", H, "U"]) + value(12, "prednet_lengths", 6, ["B"]) + value(12, "states", 1, [L, "B", H]) + value(12, "states2", 1, [L, "B", H])
    return model(g)


def joiner(p):
    g, D, H = b"", p["enc"][0].shape[1], p["pred"][0].shape[1]
    for side, src, axis in (("enc", "encoder_outputs", 2), ("pred", "decoder_outputs", 1)):
        w, b = p[side]
        g += constant(f"{side}.w", w.T) + constant(f"{side}.b", b) + constant(f"{side}.axis", np.array([axis], np.int64))
        g += node("Transpose", [src], [f"{side}.t"], perm=[0, 2, 1]) + node("MatMul", [f"{side}.t", f"{side}.w"], [f"{side}.m"])
        g += node("Add", [f"{side}.m", f"{side}.b"], [f"{side}.a"]) + node("Unsqueeze", [f"{side}.a", f"{side}.axis"], [f"{side}.o"])
    w, b = p["out"]
    g += constant("out.w", w.T) + constant("out.b", b) + node("Add", ["enc.o", "pred.o"], ["sum"]) + node(p["activation"], ["sum"], ["act"])
    g += node("MatMul", ["act", "out.w"], ["logits"]) + node("Add", ["logits", "out.b"], ["outputs"])
    g += value(11, "encoder_outputs", 1, ["B", D, "T"]) + value(11, "decoder_outputs", 1, ["B", H, "U"]) + value(12, "outputs", 1, ["B", "T", "U", len(b)])
    return model(g)


def cut(src, dst, meta):
    """Today's file up to the encoder's last frame scores; everything before stays byte for byte."""
    m = Onnx(src)
    b, tail = m.b, m.nodes[-4:]
    assert tuple(n.op for n in tail) == HEAD and tail[0].inputs[0] == ENCODED, "not the file we know"
    drop_nodes, drop = len(m.nodes) - 4, {x for n in tail for x in n.inputs if x in m.inits}
    extra = constant("frames.at", np.array([2], np.int64)) + node("Identity", [ENCODED], ["encoded"]) + node("Shape", [ENCODED], ["encoded.shape"])
    extra += node("Gather", ["encoded.shape", "frames.at"], ["encoded_len"], axis=0)  # one recording at a time, so nothing is padded
    extra += value(12, "encoded", 1, ["B", 512, "T"]) + value(12, "encoded_len", 7, ["B"])
    with open(dst, "wb") as f:
        for no, wire, v, start, stop in spans(b, 0, len(b)):
            if no == 7:
                keep, seen = [], 0
                for n2, _, v2, s2, e2 in spans(b, *v):
                    if n2 == 1:
                        seen += 1
                        if seen > drop_nodes:
                            continue
                    if n2 == 12 or n2 == 5 and m._tensor(v2)[0] in drop:
                        continue
                    keep.append((s2, e2))
                f.write(_varint(7 << 3 | 2) + _varint(sum(e - s for s, e in keep) + len(extra)))
                for s, e in keep:
                    f.write(b[s:e])
                f.write(extra)
            elif no != 14:
                f.write(b[start:stop])
        f.write(b"".join(_field(14, _field(1, k.encode()) + _field(2, str(v).encode())) for k, v in meta.items()))


# ---------- from the .nemo file ----------

def parts(state, feed="global", activation="Relu"):
    """The RNNT pieces of a NeMo checkpoint (numpy arrays), Hindi only."""
    find = lambda pattern: {k: v for k, v in state.items() if re.fullmatch(pattern, k)}
    embed = state["decoder.prediction.embed.weight"]
    layers = sorted(int(k.rsplit("_l", 1)[1]) for k in find(r"decoder\.prediction\.dec_rnn\.lstm\.weight_ih_l\d+"))
    lstms = [[state[f"decoder.prediction.dec_rnn.lstm.{n}_l{k}"] for n in ("weight_ih", "weight_hh", "bias_ih", "bias_hh")] for k in layers]
    out = find(r"joint\.joint_net\.\d+\.hi\.weight") or find(r"joint\.joint_net\.\d+\.weight")
    assert len(out) == 1, f"joint layers found: {sorted(find(r'joint.*'))}"
    name, w = out.popitem()
    b = state[name[: -len("weight")] + "bias"]
    if len(w) != COUNT + 1:
        w, b = w[CLASSES], b[CLASSES]
    if len(embed) != COUNT + 1:
        embed = embed[CLASSES] if feed == "global" else embed[[*range(COUNT), len(embed) - 1]]
    embed = np.array(embed, np.float32)
    embed[-1] = 0  # before the first piece the decoder is fed nothing
    two = lambda n: (state[f"joint.{n}.weight"].astype(np.float32), state[f"joint.{n}.bias"].astype(np.float32))
    return dict(embed=embed, lstm=lstms, enc=two("enc"), pred=two("pred"), out=(w.astype(np.float32), b.astype(np.float32)), activation=activation)


def save(out, p, encoder):
    out.mkdir(parents=True, exist_ok=False)
    cut(encoder, out / "encoder.int8.onnx", dict(vocab_size=COUNT, normalize_type="per_feature", subsampling_factor=4, pred_rnn_layers=len(p["lstm"]),
                                                 pred_hidden=p["embed"].shape[1], model_type="EncDecHybridRNNTCTCBPEModel", version=1, model_author="ai4bharat",
                                                 url="", comment="indicconformer_stt_hi_hybrid_rnnt_large, Hindi only, encoder int8 (MatMul only)"))
    (out / "decoder.onnx").write_bytes(decoder(p))
    (out / "joiner.onnx").write_bytes(joiner(p))
    names = {int(i): t for t, i in (line.rsplit(" ", 1) for line in (TODAY / "tokens.txt").read_text(encoding="utf-8").splitlines() if line.strip())}
    lines = [f"{names[FIRST + i]} {i}" for i in range(COUNT)] + [f"<blk> {COUNT}"]
    (out / "tokens.txt").write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    # sherpa-onnx joins the neighbours with the highest score first: the order of the list, as in pieces.py
    (out / "bpe.vocab").write_text("".join(f"{names[FIRST + i]}\t{-i}\n" for i in range(COUNT)), encoding="utf-8", newline="\n")
    print(out, {f.name: f.stat().st_size for f in sorted(out.iterdir())})


def export(nemo, out, feed="global", encoder="today"):
    """encoder=nemo writes the file's own encoder into today's format first; =today keeps the one we have (should be the same)."""
    import torch  # noqa: F401
    from model import checkpoint
    state = {k: v.numpy() for k, v in checkpoint(Path(nemo)).items()}
    p, src = parts(state, feed), TODAY / "model.int8.onnx"
    mine, today = from_nemo(state), Weights(src)
    off = {n: float(np.abs(mine[n] - today.get(n)).max() / (np.abs(mine[n]).max() + 1e-12)) for n in today.names()}
    worst = max(off, key=off.get)  # 8-bit rounding explains up to about 0.004
    print(f"the file's encoder against today's: largest difference {off[worst]:.4f} of the largest weight, in {worst}; decoder {p['embed'].shape}, {len(p['lstm'])} LSTM layer(s)")
    if encoder == "nemo":
        src = Path(str(out) + ".encoder.onnx")
        write(TODAY / "model.int8.onnx", src, from_nemo(state))
    save(Path(out), p, src)
    if encoder == "nemo":
        src.unlink()


def fake(out, layers=1, hidden=640, joint=640, sound=30, blank=80, written=2, calm=0):
    """Made-up numbers in the real shapes. Also proves decoder and joiner against PyTorch.
    sound, written: how much the encoder and the pieces written so far count; blank: how often nothing is written. Tuned until pieces and blanks both come up.
    calm=1: a trivial encoder instead of the real one, whose 8-bit arithmetic jumps at the smallest change of the sound: with it
    our decoding and sherpa-onnx's must agree exactly."""
    import torch
    torch.manual_seed(7)
    emb, rnn = torch.randn(COUNT + 1, hidden), torch.nn.LSTM(hidden, hidden, layers)
    enc, pred, last = torch.nn.Linear(512, joint), torch.nn.Linear(hidden, joint), torch.nn.Linear(joint, COUNT + 1)
    with torch.no_grad():
        last.weight *= 6  # clear winners, so that rounding can't decide
        last.bias[-1] += blank
        enc.weight *= sound
        pred.weight *= written / 10
    state = {"decoder.prediction.embed.weight": emb, "joint.enc.weight": enc.weight, "joint.enc.bias": enc.bias, "joint.pred.weight": pred.weight,
             "joint.pred.bias": pred.bias, "joint.joint_net.2.hi.weight": last.weight, "joint.joint_net.2.hi.bias": last.bias}
    state |= {f"decoder.prediction.dec_rnn.lstm.{k}": v for k, v in rnn.state_dict().items()}
    p = parts({k: v.detach().numpy() for k, v in state.items()})
    save(Path(out), p, TODAY / "model.int8.onnx")
    if calm:
        w = (torch.randn(512, 80, 4) * 0.05).numpy()
        g = constant("w", w) + constant("frames.at", np.array([2], np.int64)) + node("Conv", ["audio_signal", "w"], ["encoded"], strides=[4], kernel_shape=[4])
        g += node("Identity", ["length"], ["unused"]) + node("Shape", ["encoded"], ["encoded.shape"]) + node("Gather", ["encoded.shape", "frames.at"], ["encoded_len"], axis=0)
        g += value(11, "audio_signal", 1, ["B", 80, "T"]) + value(11, "length", 7, ["B"]) + value(12, "encoded", 1, ["B", 512, "F"]) + value(12, "encoded_len", 7, ["B"])
        file = Path(out) / "encoder.int8.onnx"
        meta = Onnx(file)
        keep = list(meta.meta.items())
        meta.b.close()
        meta.file.close()
        file.write_bytes(model(g, keep))
    x, h, c, want = torch.randn(1, 512, 1), torch.zeros(layers, 1, hidden), torch.zeros(layers, 1, hidden), []
    with torch.no_grad():
        for t in (COUNT, 3, 200, 41):
            y, (h, c) = rnn((emb[t] * (t != COUNT)).view(1, 1, -1), (h, c))
            want.append(last(torch.relu(enc(x[:, :, 0]) + pred(y[0]))).numpy()[0])
    np.savez(Path(out) / "proof.npz", x=x.numpy(), want=np.array(want))


# ---------- decoding ----------

class Model:
    """Same use as ctc.Model: tokens(samples) and words(tokens), with a probability per piece."""

    def __init__(self, folder, threads=4, sound="sherpa"):
        """sound: "sherpa" prepares it the way sherpa-onnx 2.0.3 does for this kind of model, "trained" the way it learnt (951)."""
        import ctc
        from ort import Ort, Session
        self.ctc, d = ctc, Path(folder)
        self.sound = dict(sherpa=ctc.AS_RNNT, trained=ctc.AS_TRAINED)[sound]
        ort = Ort()
        ort.selftest()
        self.enc, self.dec, self.join = (Session(ort, str(d / f), n) for f, n in (("encoder.int8.onnx", threads), ("decoder.onnx", 1), ("joiner.onnx", 1)))
        self.vocab = {int(i): t for t, i in (line.rsplit(" ", 1) for line in (d / "tokens.txt").read_text(encoding="utf-8").splitlines())}
        self.blank = max(self.vocab)
        meta = Onnx(d / "encoder.int8.onnx").meta
        self.shape = (int(meta["pred_rnn_layers"]), 1, int(meta["pred_hidden"]))

    def step(self, token, h, c):
        r = self.dec.run({"targets": np.array([[token]], np.int32), "target_length": np.array([1], np.int32), "states.1": h, "states.2": c})
        return r["outputs"], r["states"], r["states2"]

    def tokens(self, samples, blank_penalty=0.0):
        feats = self.ctc.normalize(self.ctc.fbank(samples, self.sound))
        if len(feats) < 9:
            return []
        enc = self.enc.run({"audio_signal": feats.T[None].copy(), "length": np.array([len(feats)], np.int64)})["encoded"]
        zero = np.zeros(self.shape, np.float32)
        out, (y, h, c) = [], self.step(self.blank, zero, zero)
        for t in range(enc.shape[2]):
            for _ in range(MAX_PER_FRAME):
                z = self.join.run({"encoder_outputs": enc[:, :, t: t + 1], "decoder_outputs": y})["outputs"].reshape(-1)
                z[self.blank] -= blank_penalty
                best = int(z.argmax())
                if best == self.blank:
                    break
                lp = z - z.max()
                lp -= np.log(np.exp(lp).sum())
                second = np.partition(lp, -2)[-2]
                tok = self.ctc.Token(best, self.vocab[best], t, 1, float(np.exp(lp[best])), float(lp[best]))
                tok.margin = float(np.exp(lp[best]) - np.exp(second))
                out.append(tok)
                y, h, c = self.step(best, h, c)
        return out

    def words(self, tokens):
        return self.ctc.Model.words(tokens)

    def text(self, tokens):
        return self.ctc.Model.text(tokens)


def sherpa(folder, threads=4, **kw):
    import sherpa_onnx
    d = Path(folder)
    return sherpa_onnx.OfflineRecognizer.from_transducer(encoder=str(d / "encoder.int8.onnx"), decoder=str(d / "decoder.onnx"), joiner=str(d / "joiner.onnx"),
                                                         tokens=str(d / "tokens.txt"), num_threads=threads, model_type="nemo_transducer", **kw)


def same_encoder(folder, x):
    """The cut encoder with today's last layer put back on by hand must give today's scores."""
    import ctc
    from ort import Ort, Session
    f = ctc.normalize(ctc.fbank(x))
    feeds = {"audio_signal": f.T[None].copy(), "length": np.array([len(f)], np.int64)}
    e = Session(Ort(), str(Path(folder) / "encoder.int8.onnx")).run(feeds)["encoded"][0]
    want = ctc.Model(TODAY).session.run(feeds)["logprobs"][0][:, CLASSES]
    w = Weights(TODAY / "model.int8.onnx")
    z = e.T @ w.get("ctc_decoder.decoder_layers.0.weight")[:, :, 0].T + w.get("ctc_decoder.decoder_layers.0.bias")
    z -= z.max(1, keepdims=True)
    z -= np.log(np.exp(z).sum(1, keepdims=True))
    print(f"cut encoder against today's whole file, {len(e.T)} frames: largest difference {np.abs(z[:, CLASSES] - want).max():.1e}")


def check(folder, *clips):
    from harder import load
    m = Model(folder)
    proof = Path(folder) / "proof.npz"
    if proof.exists():
        with np.load(proof) as z:
            h = c = np.zeros(m.shape, np.float32)
            gap = 0.0
            for t, want in zip((COUNT, 3, 200, 41), z["want"]):
                y, h, c = m.step(t, h, c)
                gap = max(gap, float(np.abs(m.join.run({"encoder_outputs": z["x"], "decoder_outputs": y})["outputs"].reshape(-1) - want).max()))
        print(f"decoder and joiner against PyTorch: largest difference {gap:.1e}")
    xs = [load(c)[at * 16000: (at + 12) * 16000] for c in clips for at in (0, 12, 24)]  # the app's pieces are at most 20 s
    xs = [x for x in xs if len(x) > 16000 and np.abs(x).max() > 0.001]
    t = time.time()
    ours = [(m.text(a), len(a)) for a in map(m.tokens, xs)]
    mine = time.time() - t
    nudge = np.random.default_rng(0)  # the 8-bit encoder jumps at the smallest change: how alike are we to ourselves then?
    again = [m.text(m.tokens((x + nudge.integers(-1, 2, len(x)) / 32768.0).astype(np.float32))) for x in xs]
    del m  # one model in memory at a time
    if proof.exists() and not (Path(folder) / "encoder.int8.onnx").stat().st_size < 1 << 24:
        same_encoder(folder, xs[0])
    r, theirs = sherpa(folder), []
    t = time.time()
    for x in xs:
        s = r.create_stream()
        s.accept_waveform(16000, x)
        r.decode_stream(s)
        theirs.append(("".join(s.result.tokens).strip(), len(s.result.tokens), len(s.result.ys_log_probs)))
    import difflib
    alike = lambda other: 100 * np.mean([difflib.SequenceMatcher(None, a[0], b, autojunk=False).ratio() for a, b in zip(ours, other)])
    print(f"same text as sherpa-onnx in {sum(a[0] == b[0] for a, b in zip(ours, theirs))} of {len(xs)} pieces, {alike([b[0] for b in theirs]):.1f} % of the letters "
          f"(ours against ours with a nudge of 1/32768: {alike(again):.1f} %); word pieces {sum(a[1] for a in ours)} / "
          f"{sum(b[1] for b in theirs)}, with a score {sum(b[2] for b in theirs)}")
    if not sum(a[1] for a in ours):
        sys.exit("nothing was written on either side: this proves nothing")
    print(f"{sum(map(len, xs)) / 16000:.0f} s of sound: ours {mine:.2f} s, sherpa-onnx {time.time() - t:.2f} s")


def lean(folder, words_file, clip, score=3.0):
    """Does leaning towards given words (one per line) load and change anything? Counts only."""
    from harder import load
    x = load(clip)[:12 * 16000]
    wanted = Path(words_file).read_text(encoding="utf-8").split()
    for kw in ({}, dict(hotwords_file=str(words_file), hotwords_score=float(score), modeling_unit="bpe", bpe_vocab=str(Path(folder) / "bpe.vocab"))):
        r = sherpa(folder, decoding_method="modified_beam_search", max_active_paths=4, **kw)
        s = r.create_stream()
        s.accept_waveform(16000, x)
        t = time.time()
        r.decode_stream(s)
        text = "".join(s.result.tokens)
        print("leaning" if kw else "plain", f"{time.time() - t:.2f} s, {len(s.result.tokens)} pieces, wanted words found {sum(text.count(w) for w in wanted)}")
        del r, s


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    plain, kw = [a for a in sys.argv[2:] if "=" not in a], dict(a.split("=", 1) for a in sys.argv[2:] if "=" in a)
    if sys.argv[1] == "fake":
        fake(*plain, **{k: int(v) for k, v in kw.items()})
    else:
        dict(export=export, check=check, lean=lean)[sys.argv[1]](*plain, **kw)


if __name__ == "__main__":
    main()
