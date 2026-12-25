"""Did a trained model really get better? Compares models with today's on the same speakers (Decision 948). Prints numbers, never words.

    python -I scripts/public-hindi/paired.py <set folder> [private eval folder] [split=practice]

Public speech: reads scores-<split>.json, so run evaluate.py score first. The user's lines: runs ctc-*-scored against ctc-scored,
drawn again line by line; an extra word counts for the line before it.
"""
import json
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evaluate import align  # noqa: E402
from kinds import private  # noqa: E402


def change(old, new, rounds=5000):
    """old, new: [errors, words] per speaker or line, same order. Change in points, 95 % range, share of draws that are better."""
    a, b = np.array(old, float), np.array(new, float)
    pick = np.random.default_rng(0).integers(0, len(a), (rounds, len(a)))
    d = 100 * (b[pick, 0].sum(1) - a[pick, 0].sum(1)) / np.maximum(a[pick, 1].sum(1), 1)
    lo, hi = np.percentile(d, [2.5, 97.5])
    return f"{100 * (b[:, 0].sum() - a[:, 0].sum()) / a[:, 1].sum():+.1f} | {lo:+.1f} to {hi:+.1f} | {100 * (d < 0).mean():.0f} %"


def lines(folder, run, which):
    out = []
    for turns, hyp in private(folder, run, which):
        owner = [i for i, t in enumerate(turns) for _ in t]
        bad = [[0, len(t)] for t in turns]
        last = 0
        for op, a, _ in align([k for t in turns for k in t], hyp):
            last = owner[a] if a is not None else last
            bad[last][0] += op != "same"
        out += bad
    return out


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    plain = [a for a in sys.argv[1:] if "=" not in a]
    kw = dict(a.split("=", 1) for a in sys.argv[1:] if "=" in a)
    scores = json.loads((Path(plain[0]) / f"scores-{kw.get('split', 'practice')}.json").read_text(encoding="utf-8"))
    print("| speech | model | change in points | 95 % range | better in |\n|---|---|---|---|---|")
    for name, s in scores.items():
        cond, cut, model, how, kind = name.split("|")
        base = scores.get("|".join((cond, cut, "today", how, kind)))
        if model != "today" and base:
            who = sorted(base["speakers"])
            print(f"| {cond}, {kind} ({len(who)} speakers) | {model} | {change([base['speakers'][w] for w in who], [s['speakers'][w] for w in who])} |")
    if len(plain) > 1:
        folder = Path(plain[1])
        for which in ("yours", "checked"):
            base = lines(folder, "ctc-scored", which)
            for r in sorted((folder / "runs").glob("ctc-*-scored")):
                print(f"| the user's lines, {which} ({len(base)}) | {r.name[4:-7]} | {change(base, lines(folder, r.name, which))} |")


if __name__ == "__main__":
    main()
