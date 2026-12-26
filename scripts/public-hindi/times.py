"""When was each word said? The transcripts only time whole stretches; today's model finds the place of every known word in them (decision 973).

    PY=C:/Users/Shubham/Desktop/second/speech-test/.venv/Scripts/python.exe
    scripts/heavy.sh 2 $PY -I scripts/public-hindi/times.py <folder with <call>_0.wav/.json, <call>_1.wav/.json> <out folder> <list> [...]
        list: a file with one call per line (first or only column; also split.tsv), or a segments.jsonl: every call with both sides in it
    $PY -I scripts/public-hindi/times.py check <out folder>        how well the words fit, in numbers

Writes <out folder>/<call>_<side>.json: [[start, end, fit, [[word, start, end], ...]], ...]; words as pieces.clean writes them.
fit: mean log-probability per frame; far below the others = the transcript doesn't match the sound. null instead of the words: unclear
speech, or letters the model doesn't have. The path is the best one through the model's scores that writes exactly these words (CTC, Viterbi).
A folder that already has a side's file keeps it, so a stopped run goes on.
"""
import json
import re
import sys
from multiprocessing import Pool
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent / "transcript-eval")]
from manifest import UNCLEAR, pieces  # noqa: E402
from pieces import BLANK, Pieces, clean  # noqa: E402

ROOT = next(p for p in HERE.parents if (p / "speech-test" / "models").exists())
TODAY = ROOT / "speech-test" / "models" / "indicconformer-hi"
FRAME, SR, MARGIN = 0.04, 16000, 0.2


def path(lp, ids):
    """For every token its first and last frame on the best path, and that path's mean score. None if the sound is too short for them."""
    states = [BLANK] + [x for i in ids for x in (i, BLANK)]
    S, T = len(states), len(lp)
    if T < len(ids) + sum(a == b for a, b in zip(ids, ids[1:])):
        return None
    cost = lp[:, states]
    skip = np.array([s % 2 == 1 and s > 1 and states[s] != states[s - 2] for s in range(S)])  # from token to token, without a blank
    best, back = np.full(S, -np.inf), np.zeros((T, S), np.int8)
    best[:2] = cost[0, :2]
    for t in range(1, T):
        one = np.concatenate([[-np.inf], best[:-1]])
        two = np.where(skip, np.concatenate([[-np.inf] * 2, best[:-2]]), -np.inf)
        come = np.stack([best, one, two])
        back[t] = come.argmax(0)
        best = come.max(0) + cost[t]
    s = S - 1 if best[S - 1] >= best[S - 2] else S - 2
    fit, where = float(best[s]) / T, np.empty(T, int)
    for t in range(T - 1, -1, -1):
        where[t] = s
        s -= int(back[t, s])
    return [(int(f[0]), int(f[-1])) for f in (np.flatnonzero(where == 2 * k + 1) for k in range(len(ids)))], fit


def side(job):
    wav, out = job
    if out.exists():
        return
    import ctc
    from harder import load
    if not hasattr(side, "model"):
        side.model, side.pieces = ctc.Model(TODAY, 4), Pieces(TODAY / "tokens.txt")
    x, rows = load(wav), []
    for p in pieces(json.loads(wav.with_suffix(".json").read_text(encoding="utf-8"))):
        s, e, text = float(p["start"]), float(p["end"]), clean(re.sub(r"[<,][a-z_ -]+[>\]]", " ", p["text"]))
        ids = side.pieces.encode(text) if text else None
        if not text and not UNCLEAR.search(p["text"]):
            continue
        found = None
        if ids and not UNCLEAR.search(p["text"]):
            a = max(0.0, s - MARGIN)
            found = path(side.model.logprobs(x[int(a * SR): int((e + MARGIN) * SR)]), ids)
        if found:
            starts = [k for k, i in enumerate(ids) if side.pieces.text[i].startswith("▁")] + [len(ids)]
            words = [[w, round(a + found[0][k][0] * FRAME, 2), round(a + (found[0][n - 1][1] + 1) * FRAME, 2)]
                     for w, k, n in zip(text.split(), starts, starts[1:])]
            assert len(words) == len(text.split()) == len(starts) - 1
        rows.append([s, e, round(found[1], 3) if found else None, words if found else None])
    tmp = out.with_suffix(".tmp")
    tmp.write_text(json.dumps(rows, ensure_ascii=False), encoding="utf-8")
    tmp.replace(out)


def calls(file):
    text = Path(file).read_text(encoding="utf-8").splitlines()
    if not file.endswith(".jsonl"):
        return {c for line in text for c in re.findall(r"[a-z0-9]+__[0-9a-f-]{30,}", line)[:1]}
    sides = {json.loads(line)["wav"].rsplit("/", 1)[-1][:-4] for line in text if '"conversation"' in line}
    return {s[:-2] for s in sides if s.endswith("_0") and s[:-2] + "_1" in sides}


def check(folder):
    rows = [r for f in sorted(Path(folder).glob("*.json")) for r in json.loads(f.read_text(encoding="utf-8"))]
    fit = np.array([r[2] for r in rows if r[3]])
    words = [w for r in rows for w in r[3] or []]
    long = np.array([w[2] - w[1] for w in words])
    print(f"{len(rows)} stretches, {len(rows) - len(fit)} without times, {len(words)} words; fit (percentiles 1, 5, 25, 50): "
          f"{np.percentile(fit, [1, 5, 25, 50]).round(2)}; a word's seconds (5, 50, 95): {np.percentile(long, [5, 50, 95]).round(2)}")


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    if sys.argv[1] == "check":
        check(sys.argv[2])
        return
    src, out = Path(sys.argv[1]), Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    names = sorted(set().union(*(calls(f) for f in sys.argv[3:])))
    with Pool(2) as pool:
        for n, _ in enumerate(pool.imap_unordered(side, [(src / f"{c}_{s}.wav", out / f"{c}_{s}.json") for c in names for s in (0, 1)]), 1):
            if n % 40 == 0:
                print(n, "sides", flush=True)
    print(f"{len(names)} calls done")


if __name__ == "__main__":
    main()
