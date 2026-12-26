"""Where a new model and today's disagree on the user's recording: whose words do other recognisers hear too? (Decision 949)

    python -I scripts/public-hindi/sides.py <private eval folder> [run ...]

The corrected lines were made by correcting today's model, so a mistake that was overlooked counts for today's model and
against every other. This check doesn't use them. It takes the words only one of the two models wrote (without small words like
है) and counts how many another recogniser wrote within 1.5 s (Whisper: 4 s, its word times are rough). "By chance" is the same
count with the times moved by 25 and 40 s. Prints numbers, never words. It says which model is more believable, not how many
words are wrong.
"""
import difflib
import json
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evaluate import words  # noqa: E402
from kinds import SMALL  # noqa: E402

JUDGES = {"nemotron": 1.5, "nemotron-lead": 1.5, "pick-whisper-all": 4.0}


def heard(folder, run):
    """Every word with its own time. Not from words.tsv: that has only the start of the piece (until 977 this check used it by mistake)."""
    pieces = json.loads((folder / "runs" / run / "pieces.json").read_text(encoding="utf-8"))["pieces"]
    return [(w["t"], k) for p in pieces for w in p["words"] for _, k in words(w["w"])]


def only(a, b):
    """The words a has and b hasn't, and the other way round."""
    left, right = [], []
    for op, i, j, p, q in difflib.SequenceMatcher(None, [k for _, k in a], [k for _, k in b], autojunk=False).get_opcodes():
        if op != "equal":
            left += a[i:j]
            right += b[p:q]
    return left, right


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    folder = Path(sys.argv[1])
    small = {k for _, k in words(SMALL)}
    today = heard(folder, "ctc-scored")
    runs = sys.argv[2:] or sorted(p.name for p in (folder / "runs").glob("ctc-*-scored"))
    print("| other recogniser | model | words only today's wrote: heard too | by chance | words only the new one wrote: heard too | by chance |\n" + "|---" * 6 + "|")
    for judge, window in JUDGES.items():
        times = {}
        for t, k in heard(folder, judge):
            times.setdefault(k, []).append(t)
        count = lambda x, shift=0: sum(any(abs(u - t - shift) <= window for u in times.get(k, ())) for t, k in x)
        for run in runs:
            cells = []
            for side in only(today, heard(folder, run)):
                side = [w for w in side if w[1] not in small]
                n = max(1, len(side))
                cells += [f"{100 * count(side) / n:.0f} % of {len(side)}", f"{100 * np.mean([count(side, s) for s in (-40, -25, 25, 40)]) / n:.0f} %"]
            print(f"| {judge} | {run[4:].removesuffix('-scored')} | " + " | ".join(cells) + " |")


if __name__ == "__main__":
    main()
