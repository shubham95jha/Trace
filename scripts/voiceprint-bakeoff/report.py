"""Scores every arm. Usage: report.py OUT.md [tags...]
Expected answers: brothers Me+1, friend Me+1, english Me+0, five 0+5 (public clip: nobody is "Me"),
family Me+3 (phone, Trace dev). meeting: no answer known; shown only.
"Me" = stand-in enrolment from the OTHER chat (friend <- brothers clip, all others <- friend clip).
Arm A: today's thresholds (diarization 0.8, link 0.6, same-window 0.8, Me 0.5, fold 0.5).
Arm B: re-fit once per model on the family recording only: diarization d and one scale a on all four
cosine thresholds (0.6a, 0.8a, 0.5a, 0.5a); pick the middle of the (d, a) region that gives Me+3; test on the rest."""
import pickle, sys
from pathlib import Path
import numpy as np
sys.path.insert(0, str(Path(__file__).parent))
from label import label, count, describe, read_tvp  # noqa: E402

W = Path(r"C:\Users\Shubham\Desktop\second\local-audio\voiceprint-2026-12-10")
REAL_ME = read_tvp(r"C:\Users\Shubham\Desktop\second\local-audio\qa-voice-test1\me.voiceprint.2026-12-07")
WANT = {"brothers": (True, 1), "friend": (True, 1), "english": (True, 0), "five": (False, 5), "family": (True, 3), "meeting": None}
RECS = ["brothers", "friend", "english", "five", "family", "meeting"]
SCALES = [0.6, 0.7, 0.8, 0.9, 1.0, 1.1]
import os
FIT = os.environ.get("FIT", "family")
out_path = sys.argv[1]
tags = sys.argv[2:] or ["cam", "r34", "r293", "e2v2", "camadv"]


def enrol(D, rec):
    return D["enroll"]["enroll-from-brothers" if rec == "friend" else "enroll-from-friend"]


def run(D, rec, d, a=1.0, me=None):
    r = D["runs"].get(d)
    if r is None: return None
    return label(r, enrol(D, rec) if me is None else me, 0.6 * a, 0.8 * a, 0.5 * a, 0.5 * a)


def fmt(c): return ("Me+" if c[0] else "0+") + str(c[1])


lines = []
P = lambda s="": lines.append(s)
summary = {}
for tag in tags:
    data = {rec: pickle.load(open(W / "pkl" / f"{tag}-{rec}.pkl", "rb")) for rec in RECS if (W / "pkl" / f"{tag}-{rec}.pkl").exists()}
    if not data: continue
    any_d = next(iter(data.values()))
    P(f"## {tag}: {any_d['model']} (dim {any_d['dim']})")
    # speed / memory
    for rec, D in data.items():
        secs = [r["dia_seconds"] for r in D["runs"].values()]
        P(f"- speed {rec}: diarization {np.median(secs):.1f} s for {D['audio_seconds']:.0f} s audio "
          f"(RTF {np.median(secs)/D['audio_seconds']:.3f}, 4 threads, busy PC); 10 s voiceprint {D['emb10s_ms']:.0f} ms; peak RAM {D['peak_mb']:.0f} MB")
    P(f"- stand-in enrolments alike: {float(np.dot(*[v/np.linalg.norm(v) for v in any_d['enroll'].values()])):.2f}")
    P("\n### Arm A: today's thresholds, by diarization threshold\n")
    ths = sorted(set().union(*[set(D["runs"]) for D in data.values()]))
    P("| diar | " + " | ".join(RECS) + " |"); P("|---" * (len(RECS) + 1) + "|")
    ok_d = []
    for d in ths:
        cells, good = [], True
        for rec in RECS:
            if rec not in data or d not in data[rec]["runs"]: cells.append(""); continue
            c = count(run(data[rec], rec, d))
            w = WANT[rec]
            mark = "" if w is None else (" ✓" if c == w else " ✗")
            if w is not None and c != w: good = False
            cells.append(fmt(c) + mark)
        if all(d in data[rec]["runs"] for rec in data if WANT[rec]) and good: ok_d.append(d)
        P(f"| {d} | " + " | ".join(cells) + " |")
    P(f"\nAll answered recordings right at diarization: {ok_d or 'none'}")
    if tag == "cam":
        P("\nCAM++ with the REAL 7 Dec enrolment at 0.8: " + "; ".join(
            f"{rec} {describe(run(data[rec], rec, 0.8, me=REAL_ME))}" for rec in RECS if rec in data and 0.8 in data[rec]["runs"]))
    P("\nAt 0.8, talk per label (stand-in enrolment): ")
    for rec in RECS:
        if rec in data and 0.8 in data[rec]["runs"]:
            res = run(data[rec], rec, 0.8)
            P(f"- {rec}: {describe(res)}; best Me similarity {res['me_best'] if res['me_best'] is None else round(res['me_best'], 2)}")
    # Arm B: fit on family only
    fit = None
    if FIT in data:
        grid = {}
        for d in sorted(data[FIT]["runs"]):
            for a in SCALES:
                grid[(d, a)] = count(run(data[FIT], FIT, d, a)) == WANT[FIT]
        good = [k for k, v in grid.items() if v]
        P(f"\n### Arm B: re-fit on {FIT} only\nFamily right at (diar, scale): {good}")
        if good:
            # middle of the region: the good point with most good neighbours, ties -> closest to (0.8, 1.0)
            ds = sorted(data[FIT]["runs"])
            def nb(k):
                i, j = ds.index(k[0]), SCALES.index(k[1])
                return sum(grid.get((ds[i + di], SCALES[j + dj]), False) for di in (-1, 0, 1) for dj in (-1, 0, 1)
                           if 0 <= i + di < len(ds) and 0 <= j + dj < len(SCALES))
            fit = max(good, key=lambda k: (nb(k), -abs(k[0] - 0.8) - abs(k[1] - 1.0)))
            cells = []
            for rec in RECS:
                if rec not in data: continue
                res = run(data[rec], rec, fit[0], fit[1])
                if res is None: cells.append(f"{rec}: (no run at {fit[0]})"); continue
                c = count(res); w = WANT[rec]
                cells.append(f"{rec} {fmt(c)}{'' if w is None else (' ✓' if c == w else ' ✗')}")
            P(f"Fitted point {fit}: " + "; ".join(cells))
    summary[tag] = (ok_d, fit)
    P("")
open(out_path, "w", encoding="utf-8").write("\n".join(lines))
print("\n".join(lines))
