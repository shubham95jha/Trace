#!/usr/bin/env python3
"""Can Trace mark the words it is unsure of? Confidence against your corrections (decision 505).

  python scripts/transcript-eval/unsure.py <eval dir> [run]        (default run: "ctc", which has word scores)

Needs a replay with the "ctc" recogniser (replay.py ctc: the model's own scores per token) and score.py run on it.
For every word the model wrote, score.py's alignment says whether you kept it (right) or changed/removed it (wrong).
Here each word's score is compared with that verdict:
  - flag rate: share of words that would be marked at a threshold;
  - precision: of the marked words, how many you really corrected;
  - recall: of the words you corrected, how many were marked;
  - missed-word recall: of the words you added (the model dropped them), how many sit right next to a marked word.
A random marking at the same rate would have precision = the share of wrong words, so that is the bar to beat
(and would put a mark next to a dropped word with chance 1 - (1 - rate)^2, shown in the last column).
Prints a table and writes <eval dir>/unsure.md (numbers only, no words).
"""
import json
import sys
from pathlib import Path


def load(eval_dir: Path, run: str, set_name: str):
    pieces = json.loads((eval_dir / "runs" / run / "pieces.json").read_text(encoding="utf-8"))["pieces"]
    words = [w for p in pieces for w in p["words"]]  # ids are their order (replay.write_words)
    verdict = {}
    missed_after = []
    for line in (eval_dir / "align" / set_name / f"{run}.align.tsv").read_text(encoding="utf-8").splitlines():
        p = line.split("\t")
        if p[0] == "H":
            wid, op = int(p[1]), p[3]
            if op == "UNCLEAR":
                verdict[wid] = None
            elif verdict.get(wid, "ok") is not None:
                verdict[wid] = "bad" if op != "SAME" or verdict.get(wid) == "bad" else "ok"
        elif p[0] == "M" and p[3] == "MISSED":
            missed_after.append(int(p[1]))
    return words, verdict, missed_after


def auc(pos, neg):
    """Chance that a random wrong word scores lower than a random right word (0.5 = no better than chance)."""
    import bisect
    neg_sorted = sorted(neg)
    total = 0.0
    for x in pos:
        lo = bisect.bisect_left(neg_sorted, x)
        hi = bisect.bisect_right(neg_sorted, x)
        total += (len(neg_sorted) - hi) + 0.5 * (hi - lo)
    return total / (len(pos) * len(neg)) if pos and neg else float("nan")


def table(words, verdict, missed_after, key, thresholds):
    scored = [(w[key], verdict[w["id"]] == "bad", w["id"]) for w in words if w["id"] in verdict and verdict[w["id"]] is not None]
    n, bad = len(scored), sum(1 for _, b, _ in scored if b)
    rows = []
    for th in thresholds:
        flagged = {i for s, _, i in scored if s < th}
        tp = sum(1 for s, b, _ in scored if b and s < th)
        near_missed = sum(1 for a in missed_after if a in flagged or (a + 1) in flagged)
        rows.append(dict(th=th, flag=len(flagged) / n, precision=tp / len(flagged) if flagged else float("nan"),
                         recall=tp / bad if bad else float("nan"), missed_recall=near_missed / len(missed_after) if missed_after else float("nan")))
    a = auc([s for s, b, _ in scored if b], [s for s, b, _ in scored if not b])
    return n, bad, rows, a


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    eval_dir = Path(sys.argv[1])
    run = sys.argv[2] if len(sys.argv) > 2 else "ctc"
    out = [f"# Unsure words: {eval_dir.name}, run {run}", ""]
    for set_name in ("checked", "yours"):
        words, verdict, missed_after = load(eval_dir, run, set_name)
        for i, w in enumerate(words):
            w["id"] = i
        for key, ths in (("min_prob", (0.3, 0.5, 0.7, 0.8, 0.9, 0.95)), ("min_margin", (0.1, 0.3, 0.5, 0.7, 0.9))):
            if key not in words[0]:
                continue
            n, bad, rows, a = table(words, verdict, missed_after, key, ths)
            out += [f"## {set_name}: {key} ({n} words, {bad} wrong = {100 * bad / n:.1f} %, {len(missed_after)} dropped; AUC {a:.2f})", "",
                    "| mark below | words marked | precision | recall (wrong words) | dropped words next to a mark | same, marking at random |", "|---|---|---|---|---|---|"]
            out += [f"| {r['th']} | {100 * r['flag']:.0f} % | {100 * r['precision']:.0f} % | {100 * r['recall']:.0f} % | {100 * r['missed_recall']:.0f} % | {100 * (1 - (1 - r['flag']) ** 2):.0f} % |" for r in rows]
            out.append("")
    (eval_dir / "unsure.md").write_text("\n".join(out), encoding="utf-8")
    print("\n".join(out))


if __name__ == "__main__":
    main()
