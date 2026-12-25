"""Hearing a recording twice (decision 974): the whole way from two passes to lines with speakers, as the app does it.

    python -I scripts/summary-test/twice.py <folder with NN-<version>.json from the two passes> practice|fresh [version ...]

Pass A cuts as today. Pass B has a more sensitive detector (0.2) and hears every speaker's stretch by itself. The words are lined up; where they
differ, the side with the higher sum of (a word's lowest certainty - FLOOR) stays, nothing written counts 0, and a tie keeps A.
A word stays under the speaker of the stretch it was heard in. Neighbouring words are one piece if either pass heard them in one stretch.
The recognised words come from the folder; only the speaker model runs here, about 10 s per call. Prints wrong words and right speaker.
"""
import json
import os
import sys
import time
from collections import Counter
from multiprocessing import Pool
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import cuts as C  # noqa: E402
import transcribe as tr  # noqa: E402

FLOOR, GAP = 0.4, 0.8


def chunks(a, b):
    """Both passes, divided wherever neither has a word beginning for GAP seconds."""
    times = sorted({w[0] for w in a} | {w[0] for w in b})
    i = j = 0
    for edge in [y - 0.01 for x, y in zip(times, times[1:]) if y - x >= GAP] + [1e9]:
        p, q = i, j
        while i < len(a) and a[i][0] < edge:
            i += 1
        while j < len(b) and b[j][0] < edge:
            j += 1
        yield a[p:i], b[q:j]


def differences(x, y):
    """The longest run of words both have in the same order; yields (i, j, p, q): x[i:j] stands against y[p:q], then one common word follows."""
    n, m = len(x), len(y)
    best = [[0] * (m + 1) for _ in range(n + 1)]
    for i in range(n - 1, -1, -1):
        for j in range(m - 1, -1, -1):
            best[i][j] = best[i + 1][j + 1] + 1 if x[i][1] == y[j][1] else max(best[i + 1][j], best[i][j + 1])
    i = j = p = q = 0
    while i < n and j < m:
        if x[i][1] == y[j][1]:
            yield p, i, q, j
            i, j = i + 1, j + 1
            p, q = i, j
        elif best[i + 1][j] >= best[i][j + 1]:
            i += 1
        else:
            j += 1
    yield p, n, q, m


def join(a, b):
    """a, b: [(time, word, certainty, speaker, stretch)] by time."""
    out = []
    worth = lambda ws: sum(w[2] - FLOOR for w in ws)
    for x, y in chunks(a, b):
        for i, j, p, q in differences(x, y):
            out += y[p:q] if worth(y[p:q]) > worth(x[i:j]) else x[i:j]
            out += x[j: j + 1]  # the word both have
    return sorted(out, key=lambda w: w[0])


def stretches(cut, turns, heard):
    """[(start, end, speaker, [(time, word, certainty)])] of one pass."""
    out = []
    for s, e, *_ in cut:
        ws = [(w[0], w[1], w[2]) for w in heard if abs(w[5] - s) < 0.011 and abs(w[6] - e) < 0.011]
        runs = tr.split(s, e, turns, tr.number("MIN_SPEAKER_RUN"))
        if len(runs) > 1:
            for i, r in enumerate(runs):
                out.append((r[0], r[1], r[2], [w for w in ws if max(k for k, q in enumerate(runs) if k == 0 or q[0] <= w[0]) == i]))
        else:
            out.append((s, e, tr.most_overlap(s, e, sorted(turns, key=lambda t: t[2])) or tr.nearest(s, e, turns), ws))
    return out


def pieces(a, b):
    """The two passes' stretches as one list of pieces (start, end, speaker, words)."""
    flat = lambda pas: sorted(((t, w, p, r[2], (r[0], r[1])) for r in pas for t, w, p in r[3]), key=lambda w: w[0])
    at = lambda pas, t: next((i for i, r in enumerate(pas) if r[0] <= t <= r[1]), None)
    out, last = [], None
    for t, w, _, who, (s, e) in join(flat(a), flat(b)):
        here = (at(a, t), at(b, t))
        if out and out[-1][2] == who and any(x is not None and x == y for x, y in zip(here, last)):
            out[-1][1] = max(out[-1][1], e)
            out[-1][3].append((t, w))
        else:
            out.append([min(s, t), e, who, [(t, w)]])
        last = here
    for x, y in zip(out, out[1:]):  # a word brings the beginning of its whole stretch along: no jumping ahead, no reaching into the next
        spoken = x[3][-1][0]
        y[0] = max(y[0], min(y[3][0][0], spoken + 0.1))
        x[1] = max(spoken, min(x[1], y[0]))
    return out


def lines(x, turns, voices, ps):
    """The tail of transcribe.transcribe: voices linked, neighbours merged."""
    fake = lambda *_: turns
    old, voices.turns = voices.turns, fake
    try:
        return tr.transcribe(x, None, voices, ready=ps)
    finally:
        voices.turns = old


def one(job):
    folder, nr, call, version = job
    if not hasattr(one, "voices"):
        one.voices = tr.Voices()
    x, d = tr.recording(call, version), json.loads((Path(folder) / f"{nr}-{version}.json").read_text(encoding="utf-8"))
    turns = one.voices.turns(x)
    a = stretches(C.CUTS["today"](x, turns, call), turns, d["today"])
    b = stretches(C.CUTS["changes-0.2"](x, turns, call), turns, d["changes-0.2"])
    return version, {n: tr.count(call, lines(x, turns, one.voices, p)) for n, p in (("today", [(s, e, who, [w[:2] for w in ws]) for s, e, who, ws in a if ws]), ("twice", pieces(a, b)))}


def main():
    folder, half, *versions = sys.argv[1:]
    calls = [l.split("\t")[:3] for f in ("split.tsv", "fresh.tsv") for l in (tr.SET / f).read_text(encoding="utf-8").splitlines()[1:]]
    got, began = {}, time.time()
    with Pool(int(os.environ.get("JOBS", 2))) as pool:
        for v, res in pool.imap_unordered(one, [(folder, nr, c, v) for nr, c, h in calls if h == half for v in versions or ("table", "clean")]):
            for n, c in res.items():
                got.setdefault((v, n), []).append(c)
    print(f"{time.time() - began:.0f} s\n| version | way | wrong | missing | extra | right speaker | right words under the right person |\n" + "|---" * 7 + "|")
    for (v, n), cs in sorted(got.items()):
        t = sum(cs, Counter())
        p = lambda k, of="true": f"{100 * t[k] / t[of]:.1f}"
        print(f"| {v} | {n} | {100 * (t['true'] - t['same'] + t['extra']) / t['true']:.1f} | {p('dropped')} | {p('extra')} | {p('right', 'compared')} | {p('right')} |")


if __name__ == "__main__":
    main()
