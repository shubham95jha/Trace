"""Joins what two decoders wrote for the same pieces of sound, by certainty (Decision 954). Prints numbers, never words.

Where they differ, the side with the higher sum of (certainty - its floor) is kept; writing nothing counts 0. The two
decoders' certainties are on different scales, so each has its own floor.

    python -I scripts/public-hindi/join.py choose <set folder> <second model>                          tries the floors on the practice half
    python -I scripts/public-hindi/join.py write  <set folder> <second model> <min|mean> <floor of today's> <floor of the second>
    python -I scripts/public-hindi/join.py own    <private eval folder> <second run> <min|mean> <floor> <floor>

<second model>: its name in <set folder>/cache, from evaluate.py run. write puts the joined text there as "join-...", for evaluate.py score
and paired.py; own writes runs/ctc-join-...-scored for score.py and sides.py. min / mean: the word's least certain piece, or the average.
choose also says how well a choice made on half of the speakers does on the other half: the honest number, as the choice can't fit them.
"""
import difflib
import json
import sys
import zlib
from collections import Counter, defaultdict
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evaluate import align, cache_file, every, manifest, vocabulary, words  # noqa: E402

CONDITIONS = ("clean", "table")
GRID = [(which, a, b) for which in (0, 1) for a in (0.3, 0.4, 0.5, 0.6, 0.7) for b in (0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8)]
WHICH = {"min": 0, "mean": 1}


def items(ws):
    """[(time, shown word, least certain, average)] -> [(key, shown word, (least, average))]"""
    return [(k, w, (lo, mean)) for _, text, lo, mean in ws for w, k in words(text)]


def differences(a, b):
    """[(words of both, None)] or [(only a's, only b's)], in order."""
    for op, i, j, p, q in difflib.SequenceMatcher(None, [w[0] for w in a], [w[0] for w in b], autojunk=False).get_opcodes():
        yield (a[i:j], None) if op == "equal" else (a[i:j], b[p:q])


def merge(parts, which, floor_a, floor_b):
    out = []
    for a, b in parts:
        worth = lambda side, floor: sum(w[2][which] - floor for w in side)
        out += b if b is not None and worth(b, floor_b) > worth(a, floor_a) else a
    return out


def certain(folder, cond, model):
    """{(recording, number of the piece): words with their certainty}, from the cache of evaluate.py run."""
    from ctc import Model, Token
    vocab = vocabulary()
    blank, out = max(vocab), {}
    for f in sorted((folder / "cache").glob(cache_file(folder, "practice", cond, "base", model, "*").name)):
        count = Counter()
        with np.load(f) as z:
            if "texts" in z and "sure" not in z:
                continue  # from before certainties were kept
            if "sure" in z:
                pieces = [json.loads(str(s)) for s in z["sure"]]
            else:
                pieces, at, ids, lps, bl = [], 0, z["ids"], z["lps"], z["blank"]
                first = (ids != blank).argmax(1)
                tok, lp = ids[np.arange(len(ids)), first], lps[np.arange(len(ids)), first]
                for n in z["sizes"]:
                    runs, prev = [], blank
                    for t in range(at, at + n):
                        b = int(tok[t]) if lp[t] >= bl[t] else blank
                        if b != blank and b == prev:
                            runs[-1][2].append(float(lp[t]))
                        elif b != blank:
                            runs.append([b, t - at, [float(lp[t])]])
                        prev = b
                    at += n
                    pieces.append([[w.start, w.text, w.min_prob, w.mean_prob] for w in
                                   Model.words([Token(b, vocab[b], t, len(p), float(np.exp(max(p))), float(np.mean(p))) for b, t, p in runs])])
            for r, p in zip(z["rec"], pieces):
                out[str(r), count[str(r)]] = p
                count[str(r)] += 1
    return out


def both(folder, cond, model):
    """{recording: the differences of all its pieces}"""
    a, b = certain(folder, cond, "today"), certain(folder, cond, model)
    a = {k: v for k, v in a.items() if k[0] in {r for r, _ in b}}
    assert b and a.keys() == b.keys(), f"{cond}: {len(a)} pieces against {len(b)}"
    out = defaultdict(list)
    for k in sorted(a):
        out[k[0]] += differences(items(a[k]), items(b[k]))
    return out


def choose(folder, model):
    rows = {i: r for i, r in every(manifest(folder, "practice"), 3).items() if r["version"] != "v1"}
    ref = {i: [k for _, k in words(r["text"])] for i, r in rows.items()}
    half = {i: zlib.crc32(r["speaker"].encode()) % 2 for i, r in rows.items()}
    size = Counter()
    for i in rows:
        size[half[i]] += len(ref[i])
    ways = [None, *GRID]  # None: today's alone
    bad = {w: Counter() for w in ways}  # (condition, half) -> errors
    for cond in CONDITIONS:
        d = both(folder, cond, model)
        for w in ways:
            for i in rows:
                hyp = [x[0] for x in (merge(d.get(i, ()), *w) if w else [x for a, _ in d.get(i, ()) for x in a])]
                bad[w][cond, half[i]] += sum(op != "same" for op, _, _ in align(ref[i], hyp))
    wer = lambda w, cond: 100 * (bad[w][cond, 0] + bad[w][cond, 1]) / sum(size.values())
    total = lambda w, h=(0, 1): sum(bad[w][c, x] for c in CONDITIONS for x in h)
    print(f"{len(rows)} recordings, {sum(size.values())} words\n| certainty | floor of today's | of the second | clean | table |\n|---|---|---|---|---|")
    for w in [None, *sorted(GRID, key=total)[:8]]:
        print(f"| {'today alone | | |' if w is None else f'{list(WHICH)[w[0]]} | {w[1]} | {w[2]} |'} {wer(w, 'clean'):.1f} | {wer(w, 'table'):.1f} |")
    worst = max(GRID, key=total)
    print(f"the worst floors tried: {list(WHICH)[worst[0]]} {worst[1:]}, {wer(worst, 'clean'):.1f} / {wer(worst, 'table'):.1f}")
    picks = {h: min(GRID, key=lambda w: total(w, (h,))) for h in (0, 1)}
    for c in CONDITIONS:
        now, then = (sum(bad[w][c, 1 - h] for h, w in p.items()) for p in (dict.fromkeys((0, 1)), picks))
        print(f"{c}, floors chosen on the other half of the speakers: {100 * now / sum(size.values()):.1f} -> {100 * then / sum(size.values()):.1f}")
    print("chosen on each half:", {h: (list(WHICH)[w[0]], *w[1:]) for h, w in picks.items()})


def write(folder, model, which, a, b):
    for cond in CONDITIONS:
        d = both(folder, cond, model)
        np.savez(cache_file(folder, "practice", cond, "base", f"join-{model}", "1/1"), rec=np.array(list(d)),
                 texts=np.array([" ".join(w[1] for w in merge(p, WHICH[which], float(a), float(b))) for p in d.values()]))


def own(folder, second, which, a, b):
    import replay
    load = lambda run: json.loads((folder / "runs" / run / "pieces.json").read_text(encoding="utf-8"))["pieces"]
    out, pieces, taken = folder / "runs" / f"ctc-join-{second.removeprefix('ctc-')}", [], Counter()
    for x, y in zip(load("ctc-scored"), load(second), strict=True):
        assert (x["start"], x["end"]) == (y["start"], y["end"])
        timed = lambda p: [(k, (w["t"], shown), (w["min_prob"], w["mean_prob"])) for w in p["words"] for shown, k in words(w["w"])]
        kept = merge(differences(timed(x), timed(y)), WHICH[which], float(a), float(b))
        pieces.append(dict(id=x["id"], start=x["start"], end=x["end"],
                           words=[dict(t=t, w=w, min_prob=c[0], mean_prob=c[1], min_margin=c[0]) for _, (t, w), c in kept]))
    out.mkdir(exist_ok=True)
    (out / "pieces.json").write_text(json.dumps(dict(variant=out.name, pieces=pieces), ensure_ascii=False), encoding="utf-8")
    replay.write_words(folder, out, pieces)
    print(f"{out.name}: {sum(len(p['words']) for p in pieces)} words")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) < 4 or sys.argv[1] not in ("choose", "write", "own"):
        sys.exit(__doc__)
    globals()[sys.argv[1]](Path(sys.argv[2]), *sys.argv[3:])
