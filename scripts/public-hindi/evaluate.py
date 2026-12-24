"""Today's model (or a trained one) on public Hindi speech, cut and decoded like the app, scored by cause (940-954).

    python -I scripts/public-hindi/evaluate.py run   <set folder> <condition> [cut=base] [model=<folder>] [part=1/2] [split=practice]
    python -I scripts/public-hindi/evaluate.py score <set folder> [split=practice] [by=kind,version] [decoders=greedy,blank-1]

<set folder>/manifest.jsonl, one recording per line: id, wav, speaker, kind (conversation | free | read), version, split
(practice | locked), text (what was said, Devanagari). `run` keeps the model's best tokens per frame in
<set folder>/cache/, so `score` can try decoders in seconds. `run` can go in parts, two at once if memory allows.

Words are compared through the app's own key (WordAlign.key, ported in lm_decode.py), so spelling variants, nuqtas and
Devanagari against Roman letters count as the same word, exactly as for the user's corrected lines. Tags like [noise] are
dropped. A word is wrong, dropped, extra, or "spelling" (one letter off with the same first and last letter).
"""
import json
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
EVAL = HERE.parent / "transcript-eval"
sys.path[:0] = [str(HERE), str(EVAL)]
from lm_decode import greedy, key  # noqa: E402

TOP = 24
CUTS = {"base": {}, "vad-0.4": {"threshold": 0.4}, "vad-0.3": {"threshold": 0.3}, "min-silence-0.5": {"min_silence": 0.5},
        "min-speech-0.1": {"min_speech": 0.1}, "max-speech-10": {"max_speech": 10.0}, "max-speech-30": {"max_speech": 30.0}}
TAGS = re.compile(r"\[[^\]]*\]|<[^>]*>|\{[^}]*\}")
WORD = re.compile(r"(?:[^\W_]|[\u0900-\u0903\u093a-\u094f\u0951-\u0957\u0962\u0963])+")


def words(text):
    """(shown word, comparison key) pairs."""
    return [(w, k) for w in WORD.findall(TAGS.sub(" ", text)) if (k := key(w))]


def manifest(folder, split):
    rows = [json.loads(line) for line in (folder / "manifest.jsonl").read_text(encoding="utf-8").splitlines()]
    return [r for r in rows if split == "all" or r["split"] == split]


def cache_file(folder, split, cond, cut, model, part):
    return folder / "cache" / f"{split}--{cond}--{cut}--{model}--{part.replace('/', 'of')}.npz"


# ---------- run ----------

def run(folder, cond, cut="base", model=None, part="1/1", split="practice", noises=None, threads=4):
    import ctc
    import replay
    from harder import Sounds, apply, load
    rows = manifest(folder, split)
    k, n = map(int, part.split("/"))
    mine = sorted(rows, key=lambda r: r["id"])[k - 1:: n]
    sounds = Sounds(noises)
    m = ctc.Model(model or replay.IC, threads)
    params = dict(replay.PHONE_VAD, **CUTS[cut])
    rec, ids, lps, blanks, sizes = [], [], [], [], []
    for r in mine:
        x = load(folder / r["wav"])
        if cond != "clean":
            other = next((o for o in rows if o["speaker"] != r["speaker"] and o["id"] > r["id"]), None) or next(o for o in rows if o["speaker"] != r["speaker"])
            x = apply(x, cond, r["id"], sounds, other=load(folder / other["wav"]) if cond == "two" else None)
        for s, e in replay.vad_pieces(x, params):
            lp = m.logprobs(x[int(s * replay.SR): int(e * replay.SR)])
            top = np.argsort(-lp, axis=1)[:, :TOP] if len(lp) else np.zeros((0, TOP), int)
            ids.append(top.astype(np.int16))
            lps.append(np.take_along_axis(lp, top, 1).astype(np.float32) if len(lp) else np.zeros((0, TOP), np.float32))
            blanks.append(lp[:, m.blank].astype(np.float32) if len(lp) else np.zeros(0, np.float32))
            sizes.append(len(lp))
            rec.append(r["id"])
    out = cache_file(folder, split, cond, cut, Path(model).name if model else "today", part)
    out.parent.mkdir(exist_ok=True)
    np.savez(out, rec=np.array(rec), sizes=np.array(sizes), ids=np.concatenate(ids), lps=np.concatenate(lps), blank=np.concatenate(blanks))
    print(f"{out.name}: {len(mine)} recordings, {len(rec)} pieces, {sum(sizes) * 0.04 / 60:.1f} min of speech")


# ---------- score ----------

def near(a, b):
    """One letter apart, same first and last letter: what the app calls a near miss."""
    if len(a) < 3 or len(b) < 3 or a[0] != b[0] or a[-1] != b[-1] or abs(len(a) - len(b)) > 1:
        return False
    if len(a) == len(b):
        return sum(x != y for x, y in zip(a, b)) <= 1
    a, b = sorted((a, b), key=len)
    return any(a == b[:i] + b[i + 1:] for i in range(len(b)))


def align(ref, hyp):
    """[(op, ref index or None, hyp index or None)], fewest errors; op: same, spelling, wrong, dropped, extra."""
    R, H = len(ref), len(hyp)
    code = {}
    a = np.array([code.setdefault(k, len(code)) for k in ref], np.int64)
    b = np.array([code.setdefault(k, len(code)) for k in hyp], np.int64)
    cost = np.zeros((R + 1, H + 1), np.int32)
    cost[0] = np.arange(H + 1)
    steps = np.arange(H + 1)
    for i in range(1, R + 1):
        row = np.empty(H + 1, np.int32)
        row[0] = i
        row[1:] = np.minimum(cost[i - 1, :-1] + (b != a[i - 1]), cost[i - 1, 1:] + 1)
        cost[i] = np.minimum.accumulate(row - steps) + steps  # extra words, all at once
    ops, i, j = [], R, H
    while i or j:
        if i and j and cost[i, j] == cost[i - 1, j - 1] + (a[i - 1] != b[j - 1]):
            i, j = i - 1, j - 1
            ops.append(("same" if a[i] == b[j] else "spelling" if near(ref[i], hyp[j]) else "wrong", i, j))
        elif i and cost[i, j] == cost[i - 1, j] + 1:
            i -= 1
            ops.append(("dropped", i, None))
        else:
            j -= 1
            ops.append(("extra", None, j))
    return ops[::-1]


def decode(z, blank, vocab, how):
    """{recording id: text} with greedy decoding, or greedy with the blank made less likely (blank-<penalty>)."""
    penalty = float(how.split("-", 1)[1]) if how.startswith("blank-") else 0.0
    out, at, ids, lps, bl = defaultdict(list), 0, z["ids"], z["lps"], z["blank"]
    nonblank = ids != blank
    first = nonblank.argmax(1)
    row = np.arange(len(ids))
    tok, lp = ids[row, first], lps[row, first]
    for r, n in zip(z["rec"], z["sizes"]):
        s = slice(at, at + n)
        toks = greedy(tok[s][:, None], lp[s][:, None], bl[s] - penalty, blank)
        out[str(r)].append("".join(vocab[t] for t in toks).replace("▁", " "))
        at += n
    return {k: " ".join(v) for k, v in out.items()}


def vocabulary():
    import replay
    v = {}
    for line in (replay.IC / "tokens.txt").read_text(encoding="utf-8").splitlines():
        if line.strip():
            t, i = line.rsplit(" ", 1)
            v[int(i)] = t
    return v


def spread(per_speaker, rounds=1000):
    """95 % range of the error rate when the speakers are drawn again."""
    a = np.array(list(per_speaker.values()), float)
    pick = np.random.default_rng(0).integers(0, len(a), (rounds, len(a)))
    s = a[pick].sum(1)
    return np.percentile(100 * s[:, 0] / s[:, 1], [2.5, 97.5])


def score(folder, split="practice", by="kind", decoders="greedy"):
    vocab = vocabulary()
    blank = max(vocab)
    rows = {r["id"]: r for r in manifest(folder, split)}
    ref = {i: words(r["text"]) for i, r in rows.items()}
    groups = defaultdict(list)
    for f in sorted((folder / "cache").glob(f"{split}--*.npz")):
        groups[tuple(f.stem.split("--")[1:4])].append(f)
    result = {}
    print(f"| condition | cut | model | decoder | {by} | words | WER | 95 % range | wrong | spelling | dropped | extra |\n" + "|---" * 12 + "|")
    for (cond, cut, model), files in groups.items():
        for how in decoders.split(","):
            text = {}
            for f in files:
                with np.load(f) as z:
                    text.update(decode(z, blank, vocab, how))
            counts, speakers = defaultdict(Counter), defaultdict(lambda: defaultdict(lambda: [0, 0]))
            for i, r in rows.items():
                hyp = words(text.get(i, ""))
                ops = align([k for _, k in ref[i]], [k for _, k in hyp])
                for g in {"all", "/".join(str(r[b]) for b in by.split(","))}:
                    c = counts[g]
                    c.update(o for o, _, _ in ops)
                    c["ref"] += len(ref[i])
                    s = speakers[g][r["speaker"]]
                    s[0] += sum(o != "same" for o, _, _ in ops)
                    s[1] += len(ref[i])
            for g, c in sorted(counts.items()):
                pct = lambda *k: 100 * sum(c[x] for x in k) / max(1, c["ref"])
                lo, hi = spread(speakers[g])
                result["|".join((cond, cut, model, how, g))] = dict(c, wer=pct("wrong", "spelling", "dropped", "extra"))
                print(f"| {cond} | {cut} | {model} | {how} | {g} | {c['ref']} | {pct('wrong', 'spelling', 'dropped', 'extra'):.1f} | {lo:.1f}-{hi:.1f} | "
                      f"{pct('wrong'):.1f} | {pct('spelling'):.1f} | {pct('dropped'):.1f} | {pct('extra'):.1f} |")
    (folder / f"scores-{split}.json").write_text(json.dumps(result, indent=1), encoding="utf-8")


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    plain = [a for a in sys.argv[3:] if "=" not in a]
    kw = dict(a.split("=", 1) for a in sys.argv[3:] if "=" in a)
    if sys.argv[1] == "run":
        run(Path(sys.argv[2]), *plain, **kw)
    else:
        score(Path(sys.argv[2]), **kw)


if __name__ == "__main__":
    main()
