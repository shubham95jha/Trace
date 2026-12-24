"""Are the mistakes on public speech the same kind as on the user's lines? (decisions 940-954) Prints numbers, never words.

    python -I scripts/public-hindi/kinds.py <set folder> <private eval folder> [run=ctc-scored] [conditions=clean,table,quiet]

Both sides go through evaluate.py's aligner. The user's side: `yours` (every corrected line) and `checked` (the stretch
corrected from start to end, short turns included). A "turn" is a line there and a transcribed stretch in the public set.
"""
import json
import re
import sys
from collections import Counter
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evaluate import align, decode, every, manifest, vocabulary, words  # noqa: E402

SMALL = "है हैं में का की के को से तो भी ही ना न हाँ जी और था थी हो पे पर ये वो कि"


def tally(turns_and_hyp):
    """turns_and_hyp: (list of turns, each a list of keys; the model's keys) per recording."""
    small = {k for _, k in words(SMALL)}
    c, g = Counter(), {n: Counter() for n in ("first word", "1-2 words", "3-6 words", "7+ words", "small words", "other words")}
    for turns, hyp in turns_and_hyp:
        ref, tags = [], []
        for t in turns:
            for j, k in enumerate(t):
                ref.append(k)
                tags.append(["1-2 words" if len(t) < 3 else "3-6 words" if len(t) < 7 else "7+ words", "small words" if k in small else "other words"]
                            + ["first word"] * (j == 0))
        for op, a, _ in align(ref, hyp):
            c[op] += 1
            for n in tags[a] if a is not None else ():
                g[n][op] += 1
    n = sum(v for k, v in c.items() if k != "extra")
    bad = c["wrong"] + c["spelling"] + c["dropped"] + c["extra"]
    share = lambda k: f"{100 * c[k] / bad:.0f} %"
    rows = [str(n), f"{100 * bad / n:.1f} %", share("wrong"), share("spelling"), share("dropped"), share("extra")]
    for x in g.values():
        m = sum(x.values())
        rows.append(f"{100 - 100 * x['same'] / m:.0f} / {100 * x['dropped'] / m:.0f} ({m})" if m else "-")
    return rows


def private(folder, run, which):
    """One line per turn, "[mm:ss] Speaker: text"; the model's words come from the run's own files."""
    ref = (folder / ("reference-yours.md" if which == "yours" else "reference.md")).read_text(encoding="utf-8")
    turns = []
    for line in ref.splitlines():
        m = re.match(r"^\[(\d+):(\d+)\]\s*[^:]*:\s*(.*)$", line)
        if m:
            turns.append((int(m[1]) * 60 + int(m[2]), [k for _, k in words(m[3])]))
    rows = [line.split("\t") for line in (folder / "runs" / run / ("words-yours.tsv" if which == "yours" else "words.tsv")).read_text(encoding="utf-8").splitlines()]
    if which == "checked":
        lo, hi = (int(t.split(":")[0]) * 60 + int(t.split(":")[1]) for t in json.loads((folder / "meta.json").read_text())["range"])
        turns = [t for t in turns if lo <= t[0] < hi]
        rows = [r for r in rows if lo <= int(float(r[1])) < hi]
    return [([t for _, t in turns], [k for r in rows for _, k in words(r[2])])]


def public(folder, cond, kind, take=3):
    rows = {i: r for i, r in every(manifest(folder, "practice"), take).items() if r["version"] != "v1" and r["kind"] == kind}
    vocab, text = vocabulary(), {}
    for f in (folder / "cache").glob(f"practice--{cond}--base--today--*.npz"):
        with np.load(f) as z:
            text.update(decode(z, max(vocab), vocab, "greedy"))
    return [([[k for _, k in words(p)] for *_, p in r["pieces"]], [k for _, k in words(text.get(i, ""))]) for i, r in rows.items()]


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    kw = dict(a.split("=", 1) for a in sys.argv[3:])
    folder, own = Path(sys.argv[1]), Path(sys.argv[2])
    head = ["audio", "words", "WER", "wrong", "spelling", "dropped", "extra", "first word", "1-2 words", "3-6 words", "7+ words", "small words", "other words"]
    print("Shares of all errors; then, per group: % not right / % dropped (words)\n| " + " | ".join(head) + " |\n" + "|---" * len(head) + "|")
    for which in ("yours", "checked"):
        print("| " + " | ".join([which, *tally(private(own, kw.get("run", "ctc-scored"), which))]) + " |")
    for cond in kw.get("conditions", "clean,noise,echo,quiet,table,two").split(","):
        for kind in ("conversation", "free"):
            print("| " + " | ".join([f"{cond}, {kind}", *tally(public(folder, cond, kind))]) + " |")


if __name__ == "__main__":
    main()
