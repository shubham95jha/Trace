"""Teaches IndicConformer on public Hindi speech, in steps that survive a stop (decisions 940-954).

    python scripts/public-hindi/train.py <segments.jsonl> <run folder> [key=value ...]
    python scripts/public-hindi/train.py export <run folder> <new model folder> [mix=1.0]

segments.jsonl: one short stretch per line: wav (relative to that file), start, end (s), text (Devanagari), speaker.
Start it again with the same run folder and it goes on from the last save. A file called STOP in the run folder ends it
cleanly. Never point it at local-audio/transcript-eval: the user's corrected lines are the exam.

  start=<model.int8.onnx>  what to start from (or a .nemo file)     minutes=0   stop after this long (0 = no limit)
  layers=8                 how many of the 17 blocks, from the top, may change (fewer = less memory and time)
  lr=2e-5  passes=3        warm=100 steps                           seconds=16  of audio per small batch
  gather=4                 small batches per step                   harder=0.5  share of stretches made harder
  sounds=<RIRS folder>     echoes and noises                        save=10     minutes between saves
  device=cpu               or xpu (needs Intel's build of PyTorch)  threads=8
  two=1                    a stranger's quiet voice among the harder sounds, whose words the model must NOT write; 0 for mixed.py's lists,
                           where every voice counts; more than 1: that much more often
  near=3  far=10           how many dB the stranger is below the speaker, from and to

mix (export): 1.0 = the trained weights, 0.5 = halfway between today's and the trained ones, which often keeps read speech
safe. The file is written by weights.py in the app's own format.
"""
import json
import os
import sys
import time
import wave
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
import torch

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent / "transcript-eval")]
import ctc  # noqa: E402
from harder import SR, Sounds, apply, level, loop  # noqa: E402
from model import load  # noqa: E402
from pieces import CLASSES, Pieces, clean  # noqa: E402
from weights import Weights, write  # noqa: E402

ROOT = next(p for p in HERE.parents if (p / "speech-test" / "models").exists())
TODAY = ROOT / "speech-test" / "models" / "indicconformer-hi"
DEFAULTS = dict(start=str(TODAY / "model.int8.onnx"), layers=8, lr=2e-5, passes=3, warm=100, seconds=16.0, gather=4, harder=0.5,
                sounds="", save=10.0, minutes=0.0, device="cpu", threads=8, seed=1, two=1, near=3.0, far=10.0)
PLACE = {c: i for i, c in enumerate(CLASSES)}


def segments(path, pieces):
    """The usable stretches, shortest first: 1-16 s, all letters known, and long enough for their text."""
    out, dropped = [], 0
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        r = json.loads(line)
        wav, secs = (Path(path).parent / r["wav"]).resolve(), r["end"] - r["start"]
        for part in r.get("parts", []):
            part[0] = str((Path(path).parent / part[0]).resolve())
        if any("transcript-eval" in Path(f).parts for f in (wav, *(p[0] for p in r.get("parts", [])))):
            sys.exit("the user's corrected recordings are the exam, never training material")
        ids = pieces.encode(clean(r["text"])) if clean(r["text"]) else [] if r["kind"] == "noise" else None
        if ids is None or not 1.0 <= secs <= 16.0 or len(ids) + sum(a == b for a, b in zip(ids, ids[1:])) > secs * 25 - 2:
            dropped += 1
            continue
        out.append(dict(r, wav=str(wav), ids=[PLACE[i] for i in ids], secs=secs))
    print(f"{len(out)} stretches, {sum(r['secs'] for r in out) / 3600:.2f} h; {dropped} left out", flush=True)
    return out


def batches(rows, seconds, seed):
    """Similar lengths together, the batches in random order: the same order for the same seed, so a restart can go on."""
    rng = np.random.default_rng(seed)
    order = sorted(range(len(rows)), key=lambda i: rows[i]["secs"] * rng.uniform(0.9, 1.1))
    out, cur = [], []
    for i in order:
        if cur and (len(cur) + 1) * max(rows[j]["secs"] for j in [*cur, i]) > seconds:
            out.append(cur)
            cur = []
        cur.append(i)
    out.append(cur)
    return [out[i] for i in rng.permutation(len(out))]


def stretch(wav, start, end):
    """Only these seconds of a recording (first channel, 16 kHz), read without ffmpeg: on this PC starting it takes 1.5 s, more than the
    learning itself (26 Dec). Half a second more on both sides, so that changing the sample rate leaves no edge."""
    with wave.open(str(wav)) as f:
        rate, wide = f.getframerate(), f.getnchannels()
        assert f.getsampwidth() == 2, wav
        a, b = max(0, int(start * rate) - rate // 2), min(f.getnframes(), int(end * rate) + rate // 2)
        f.setpos(a)
        x = np.frombuffer(f.readframes(b - a), np.int16)[::wide].astype(np.float32) / 32768.0
    n = int(end * SR) - int(start * SR)
    if rate != SR:
        size = -(-len(x) // rate) * rate  # whole seconds, so both lengths are whole numbers
        x = np.fft.irfft(np.fft.rfft(x, size)[: size // rate * SR // 2 + 1], size // rate * SR)[: len(x) * SR // rate].astype(np.float32) * (SR / rate)
    at = int(start * SR) - round(a * SR / rate)
    return np.round(x[at: at + n] * 32768).clip(-32768, 32767) / np.float32(32768)  # 16 bits, as ffmpeg gives it: the empty bands above a phone line depend on it


def sound(r, sounds, rng):
    """A row's sound: a stretch of one recording, or several laid over each other or in a row (mixed.py), or a noise without any words."""
    if r["kind"] == "noise":
        x = loop(sounds.pick("noises", rng), int(r["end"] * SR), rng)
        return x * 10 ** ((rng.uniform(-50, -25) - level(x)) / 20)
    if "parts" not in r:
        return stretch(r["wav"], r["start"], r["end"])
    x = np.zeros(int(r["end"] * SR), np.float32)
    for wav, start, end, at, db in r["parts"]:
        p, a = stretch(wav, start, end)[: len(x) - int(at * SR)], int(at * SR)
        x[a: a + len(p)] += p * 10 ** (min(30, db - (level(p) + 20 if r.get("even") else 0)) / 20)
    if r.get("even"):  # no dead silence between the parts
        x += np.random.default_rng(len(x)).normal(0, 10 ** (-65 / 20), len(x)).astype(np.float32)
    return x * min(1.0, 0.99 / max(1e-9, float(np.abs(x).max())))


def features(rows, picked, sounds, share, seed, two=1, below=(3, 10)):
    feats, rng = [], np.random.default_rng(seed)
    for i in picked:
        r = rows[i]
        x = sound(r, sounds, rng)
        if rng.random() < share and r["kind"] != "noise":
            cond = ("echo", "noise", "quiet", "table", *["two"] * two)[int(rng.integers(4 + two))]
            y = None
            while cond == "two" and (y is None or level(y) < -60):  # one person's stretch, not a silent one
                o = rows[int(rng.integers(len(rows)))]
                y = stretch(o["wav"], o["start"], o["end"]) if o["kind"] != "noise" and "parts" not in o and o["speaker"] != r["speaker"] else None
            x = apply(x, cond, f"{seed}-{i}", sounds, other=y, strength=below if cond == "two" else None)
        f = ctc.normalize(ctc.fbank(x))
        for _ in range(2):  # SpecAugment: a band of pitches and a moment blanked out
            b = int(rng.integers(0, 15))
            at = int(rng.integers(0, 80 - b))
            f[:, at: at + b] = 0
            w = int(rng.integers(0, max(1, min(25, len(f) // 10))))
            at = int(rng.integers(0, len(f) - w))
            f[at: at + w] = 0
        feats.append(torch.from_numpy(f))
    lengths = torch.tensor([len(f) for f in feats])
    return torch.nn.utils.rnn.pad_sequence(feats, batch_first=True), lengths


def save(folder, net, opt, state):
    names = {n for n, p in net.named_parameters() if p.requires_grad}
    tmp = folder / "last.pt.tmp"
    torch.save(dict(state, net={k: v for k, v in net.state_dict().items() if k in names}, opt=opt.state_dict()), tmp)
    os.replace(tmp, folder / "last.pt")  # a stop while saving never spoils the last good save


def train(path, folder, **kw):
    c = {k: type(v)(kw.get(k, v)) for k, v in DEFAULTS.items()}
    folder.mkdir(parents=True, exist_ok=True)
    settings = folder / "settings.json"
    if settings.exists():
        old = json.loads(settings.read_text())
        c = {**DEFAULTS, **old, **{k: c[k] for k in ("minutes", "save", "threads", "device")}}
        print("going on with this run's own settings")
    settings.write_text(json.dumps(c, indent=1))
    torch.set_num_threads(c["threads"])
    torch.manual_seed(c["seed"])
    rows = segments(path, Pieces(TODAY / "tokens.txt"))
    sounds = Sounds(c["sounds"] or None, part="train")
    net = load(c["start"])
    for p in net.parameters():
        p.requires_grad_(False)
    for part in [*net.encoder.layers[17 - c["layers"]:], net.ctc_decoder]:
        for p in part.parameters():
            p.requires_grad_(True)
    net.checkpoint = True
    state = dict(batch=0, step=0, seconds=0.0)
    if (folder / "last.pt").exists():
        kept = torch.load(folder / "last.pt", map_location="cpu", weights_only=True)
        net.load_state_dict(kept["net"], strict=False)
        state = {k: kept[k] for k in state}
    net.to(c["device"]).train()
    params = [p for p in net.parameters() if p.requires_grad]
    opt = torch.optim.AdamW(params, lr=c["lr"], betas=(0.9, 0.98), weight_decay=1e-3)
    if state["step"]:
        opt.load_state_dict(kept["opt"])
        del kept
    plan = [(p, b) for p in range(c["passes"]) for b in batches(rows, c["seconds"], c["seed"] + p)]
    total = len(plan) // c["gather"]
    print(f"{sum(p.numel() for p in params) / 1e6:.0f} M numbers may change; {len(plan)} small batches, {total} steps", flush=True)
    began = saved = told = time.time()
    losses, heard = [], 0.0
    ahead = ThreadPoolExecutor(3)  # the next batches' sound is made while this one is learned from
    make = lambda n: ahead.submit(features, rows, plan[n][1], sounds, c["harder"], c["seed"] * 1_000_003 + n, c["two"], (c["near"], c["far"])) if n < len(plan) else None
    ready = [make(n) for n in range(state["batch"], state["batch"] + 6)]
    for n in range(state["batch"], len(plan)):
        feats, lengths = ready.pop(0).result()
        ready.append(make(n + 6))
        lp, out = net(feats.to(c["device"]), lengths.to(c["device"]))
        ids = [rows[i]["ids"] for i in plan[n][1]]
        loss = torch.nn.functional.ctc_loss(lp.transpose(0, 1).cpu(), torch.tensor([t for x in ids for t in x], dtype=torch.long), out.cpu(),
                                            torch.tensor([len(x) for x in ids]), blank=len(CLASSES) - 1, reduction="none", zero_infinity=True)
        loss = (loss / torch.tensor([len(x) or 20 for x in ids])).mean()  # per word piece; a noise counts like a stretch of 20
        (loss / c["gather"]).backward()
        losses.append(float(loss.detach()))
        heard += float(lengths.sum()) / 100
        if (n + 1) % c["gather"]:
            continue
        s = state["step"]
        for g in opt.param_groups:
            g["lr"] = float(c["lr"] * min(1.0, (s + 1) / c["warm"]) * (0.05 + 0.95 * 0.5 * (1 + np.cos(np.pi * min(1.0, s / max(1, total))))))  # a plain number: the strict loader takes nothing else
        size = torch.nn.utils.clip_grad_norm_(params, 1.0)
        if torch.isfinite(size):
            opt.step()
        opt.zero_grad(set_to_none=True)
        state.update(batch=n + 1, step=s + 1)
        now = time.time()
        if now - told > 30 or s == 0:
            told = now
            print(f"step {s + 1}/{total}  loss {np.mean(losses[-50:]):.3f}  {heard / (now - began):.2f} s of audio per second", flush=True)
        stop = (folder / "STOP").exists() or (c["minutes"] and now - began > c["minutes"] * 60)
        if stop or now - saved > c["save"] * 60:
            saved = now
            save(folder, net, opt, state)
        if stop:
            print(f"stopped at step {s + 1}; the same command goes on")
            ahead.shutdown(cancel_futures=True)
            return
    save(folder, net, opt, state)
    print("finished")


def export(folder, out, mix=1.0):
    kept = torch.load(folder / "last.pt", map_location="cpu", weights_only=True)["net"]
    start = json.loads((folder / "settings.json").read_text())["start"]
    whole = {k: v for k, v in load(start).state_dict().items()}
    whole.update({k: (1 - mix) * whole[k] + mix * v for k, v in kept.items()})
    app = Weights(TODAY / "model.int8.onnx")
    changed = set(app.names()) if not start.endswith(".onnx") else set(kept)
    out.mkdir(parents=True, exist_ok=False)
    write(TODAY / "model.int8.onnx", out / "model.int8.onnx", {n: whole[n].numpy() for n in app.names() if n in changed})
    (out / "tokens.txt").write_bytes((TODAY / "tokens.txt").read_bytes())
    print(out / "model.int8.onnx", (out / "model.int8.onnx").stat().st_size, "bytes,", len(changed), "weights new")


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    args = [a for a in sys.argv[1:] if "=" not in a]
    kw = dict(a.split("=", 1) for a in sys.argv[1:] if "=" in a)
    if args[0] == "export":
        export(Path(args[1]), Path(args[2]), float(kw.get("mix", 1.0)))
    else:
        train(Path(args[0]), Path(args[1]), **kw)


if __name__ == "__main__":
    main()
