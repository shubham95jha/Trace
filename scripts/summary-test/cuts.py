"""Can other cuts win back the words the voice detector loses? On whole calls (transcribe.py), one change at a time against today.

    PY=C:/Users/Shubham/Desktop/second/speech-test/.venv/Scripts/python.exe             (Git Bash, in the repo's top folder)
    scripts/heavy.sh 2 $PY -I scripts/summary-test/cuts.py run today <variant> ... > <file> 2>&1    18 practice calls, then the table
    scripts/heavy.sh 2 $PY -I scripts/summary-test/cuts.py run locked today <variant> > <file> 2>&1   the final check, once
    $PY -I scripts/summary-test/cuts.py score [locked]                                                only the table
    $PY -I scripts/summary-test/cuts.py recount                                                       count all stored results again
    scripts/heavy.sh 2 $PY -I scripts/summary-test/cuts.py own today <variant> ... > <file> 2>&1    the user's own recording (private):
        writes runs/cut-<variant>/ into its eval folder, like replay.py; then transcript-eval/score.py <eval folder> cut-today cut-<variant>

Variants: see CUTS. Each call in three versions: clean, table, and "noise": the noise of the table version by itself, without a word.
Everything after the cutting is today's app: the words, the split between speakers, the names of the speakers.
Results (with text) in local-audio/summary-test-2026-12-25/cuts/<variant>/.

Worth building only if (agreed before measuring), all words of the practice calls together:
  table at least 1.5 points fewer wrong words, more than chance; clean at most 0.5 more; right speaker at most 1 point lower in both;
  in the noise alone no more words than today, and in the calls at most 0.5 points more extra words;
  the user's own recording at most 0.7 worse. Then the best one, once, on the locked calls.
Outcome: voices-if-deaf passes on the practice calls, but not on the locked ones (noise alone 93 -> 278 words, right speaker -1.05).
Chance: every call's difference gets its sign by lot, in all 2^18 ways; p = how often the sum is at least as big as the measured one.
"""
import json
import sys
import time
import zlib
from collections import Counter
from multiprocessing import Pool
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import transcribe as tr  # noqa: E402
from harder import ABOVE_NOISE, convolve, level, loop  # noqa: E402

SR, VAD = tr.SR, tr.replay.PHONE_VAD
OUT = tr.SET / f"cuts{tr.NAME}"  # with another speech model (TRACE_IC), its folder's name comes behind
OWN = tr.replay.SPEECH_TEST.parent / "local-audio/transcript-eval/car-2026-12-05"
VERSIONS = ("table", "clean", "noise")


# ---------- the cuts: (sound, the speaker model's turns, call) -> [(start, end)], or (start, end, fewest words) ----------

def silero(x, **change):
    return tr.replay.vad_pieces(x, VAD | change)


def chop(x, s, e, longest=VAD["max_speech"]):
    """Pieces no longer than `longest`, cut at the quietest 0.3 s in the second half of what is allowed."""
    out, w = [], int(0.3 * SR)
    while e - s > longest:
        a = int((s + longest / 2) * SR)
        c = np.concatenate([[0], np.cumsum(x[a: int((s + longest) * SR)].astype(np.float64) ** 2)])
        out.append((s, (a + int(np.argmin(c[w:] - c[:-w])) + w // 2) / SR))
        s = out[-1][1]
    return out + [(s, e)]


def said(call):
    """The true times: from the first word of a stretch to its last, both people together; joined if less than 0.3 s apart (as Silero does)."""
    spans = []
    for side in (0, 1):
        stretches = json.loads((tr.SOUND / "train-v5" / f"{call}_{side}.json").read_text(encoding="utf-8"))["normalized"]
        spans += [(p["start"], p["end"]) for p in stretches if tr.words(p["text"])]
    out = []
    for s, e in sorted(spans):
        if out and s - out[-1][1] < VAD["min_silence"]:
            out[-1][1] = max(out[-1][1], e)
        else:
            out.append([s, e])
    return out


def beyond(turns, pieces, least):
    """The stretches of at least `least` s in which the speaker model hears somebody and there is no piece."""
    on = np.zeros(int(100 * max([t[1] for t in turns], default=0)) + 2, bool)  # one mark per 10 ms
    for s, e, _ in turns:
        on[int(100 * s): int(100 * e)] = True
    for s, e in pieces:
        on[int(100 * s): int(100 * e) + 1] = False
    edges = np.flatnonzero(np.diff(np.concatenate([[False], on, [False]]).astype(int))).reshape(-1, 2) / 100
    return [(float(s), float(e)) for s, e in edges if e - s >= least]


def with_voices(x, turns, share=0.0, words=0):
    """Today's pieces, and those where only the speaker model hears somebody: in a 10-minute window in which these are at least `share` of
    the speech found, and only if at least `words` words come out."""
    today, window = silero(x), tr.number("WINDOW_SECONDS")
    new, out = beyond(turns, today, tr.number("MIN_SPEAKER_RUN")), list(today)
    for w in {s // window for s, _ in new}:
        a, b = (sum(e - s for s, e in part if s // window == w) for part in (today, new))
        if b >= share * (a + b):
            out += [(*p, words) for s, e in new if s // window == w for p in chop(x, s, e)]
    return sorted(out)


def at_changes(turns, pieces):
    """The pieces, divided where the speaker changes: every stretch is heard on its own, not just written under its own speaker."""
    return [run[:2] for s, e in pieces for run in tr.split(s, e, turns, tr.number("MIN_SPEAKER_RUN")) or [(s, e)]]


CUTS = {
    "today": lambda x, turns, call: silero(x),
    "true": lambda x, turns, call: [p for s, e in said(call) for p in chop(x, s, min(e, len(x) / SR))],  # the ceiling
    "silero-0.35": lambda x, turns, call: silero(x, threshold=0.35),
    "silero-0.2": lambda x, turns, call: silero(x, threshold=0.2),
    "voices": lambda x, turns, call: with_voices(x, turns),
    "even": lambda x, turns, call: silero(tr.replay.apply_gain(x, "agc:1.0")),  # every second equally loud, for the detector only
    "gtcrn": lambda x, turns, call: silero(tr.replay.denoise(x, "gtcrn")),  # noise removed, for the detector only
    "none": lambda x, turns, call: chop(x, 0.0, len(x) / SR),  # no detector
    "changes": lambda x, turns, call: at_changes(turns, silero(x)),
    "changes-0.35": lambda x, turns, call: at_changes(turns, silero(x, threshold=0.35)),
    "changes-0.2": lambda x, turns, call: at_changes(turns, silero(x, threshold=0.2)),
    "voices-if-deaf": lambda x, turns, call: with_voices(x, turns, 0.1, 3),  # made after the others, from what they showed
}


# ---------- the calls ----------

def noise_alone(call):
    """The noise of the table version, exactly as loud as it is there, without the call. Same steps as harder.apply."""
    x, sounds = tr.recording(call, "clean"), tr.models()[2]
    rng = np.random.default_rng(zlib.crc32(f"table|{call}".encode()))
    y = convolve(x, sounds.pick("rirs", rng))
    n = loop(sounds.pick("noises", rng), len(y), rng)
    n = n * 10 ** ((level(y) - rng.uniform(*ABOVE_NOISE["table"]) - level(n)) / 20)
    down = min(1, 0.99 / np.abs(y + n).max())
    assert np.abs((y + n) * down - tr.recording(call, "table")).max() < 1e-4
    return (np.round(n * down * 32767) / 32768).astype(np.float32)


def one(job):
    name, nr, call, version = job
    rec, voices, _ = tr.models()
    cuts = []
    lines = tr.transcribe(noise_alone(call) if version == "noise" else tr.recording(call, version), rec, voices,
                          lambda x, turns: cuts.extend(CUTS[name](x, turns, call)) or cuts)
    n = tr.count(call, lines, cuts) if version != "noise" else Counter()
    n["written"] = sum(len(tr.words(w)) for *_, pieces in lines for p in pieces for _, w in p)
    file = OUT / name / f"{nr}-{version}.json"
    file.parent.mkdir(parents=True, exist_ok=True)
    file.write_text(json.dumps(dict(count=n, cuts=cuts, lines=lines), ensure_ascii=False), encoding="utf-8")


def recount(job):
    """Counts a stored result again, after a change in how words are compared."""
    file, call = job
    d = json.loads(file.read_text(encoding="utf-8"))
    d["count"] = tr.count(call, d["lines"], d["cuts"]) | Counter(written=d["count"]["written"])
    file.write_text(json.dumps(d, ensure_ascii=False), encoding="utf-8")


def chance(d):
    if len(d) > 20:  # too many ways to try them all: 200,000 random ones
        x, rng = np.array(d, float), np.random.default_rng(1)
        hits = sum(int((np.abs(rng.choice([-1, 1], (20000, len(x))) @ x) >= abs(x.sum()) - 1e-9).sum()) for _ in range(10))
        return (hits + 1) / 200001
    sums = np.zeros(1)
    for x in d:
        sums = np.concatenate([sums + x, sums - x])
    return float(np.mean(np.abs(sums) >= abs(sum(d))))


def table(numbers):
    """All calls together, in points of the true words. misheard = another word or another spelling."""
    kept = lambda name, version: [Counter(json.loads((OUT / name / f"{nr}-{version}.json").read_text(encoding="utf-8"))["count"]) for nr in numbers]
    wrong = lambda n: n["true"] - n["same"] + n["extra"]
    print("| version | cut | wrong | against today | calls better / worse | missing | of these never heard | extra | misheard | right speaker |\n" + "|---" * 10 + "|")
    for version in ("table", "clean"):
        for name in [n for n in CUTS if (OUT / n / f"{numbers[-1]}-{version}.json").exists()]:
            each, all_, today = kept(name, version), Counter(), kept("today", version)
            for n in each:
                all_.update(n)
            part = lambda *what: f"{100 * sum(all_[w] for w in what) / all_['true']:.1f}"
            d = [wrong(a) - wrong(b) for a, b in zip(each, today)]
            print(f"| {version} | {name} | {100 * wrong(all_) / all_['true']:.1f} | {100 * sum(d) / all_['true']:+.1f} (p {chance(d):.3f}) | {sum(x < 0 for x in d)} / {sum(x > 0 for x in d)} "
                  f"| {part('dropped')} | {part('unheard')} | {part('extra')} | {part('wrong', 'spelling')} | {100 * all_['right'] / all_['compared']:.1f} |")
    print("Words written in the noise alone:", ", ".join(f"{name} {sum(n['written'] for n in kept(name, 'noise'))}" for name in CUTS if (OUT / name / f"{numbers[-1]}-noise.json").exists()))


# ---------- the user's own recording ----------

def own(name):
    """Written like a run of replay.py. Prints numbers only."""
    x, (rec, voices, _) = tr.replay.read_wav(OWN / "audio.wav"), tr.models()
    file, window = OWN / "runs/cut-turns.json", int(tr.number("WINDOW_SECONDS") * SR)
    if not file.exists():  # who speaks when, window by window as in the app
        file.write_text(json.dumps([(w / SR + t.start, w / SR + t.end, [w // window, t.speaker]) for w in range(0, len(x), window)
                                    for t in voices.diarizer.process(x[w: w + window]).sort_by_start_time()]))
    turns, began = [(s, e, tuple(who)) for s, e, who in json.loads(file.read_text())], time.time()
    cuts, result = CUTS[name](x, turns, None), []
    for i, (s, e, *least) in enumerate(cuts):
        ws = [dict(w, t=round(s + w["t"], 3)) for w in rec.words(x[round(s * SR): round(e * SR)])]
        result.append(dict(id=i, start=round(s, 3), end=round(e, 3), words=ws if len(ws) >= (*least, 0)[0] else []))
    out = OWN / "runs" / f"cut-{name}"
    out.mkdir(exist_ok=True)
    (out / "pieces.json").write_text(json.dumps(dict(variant=f"cut-{name}", pieces=result), ensure_ascii=False), encoding="utf-8")
    tr.replay.write_words(OWN, out, result)
    today = set(silero(x))
    new = [p for p, c in zip(result, cuts) if c not in today]
    print(f"{name}: {len(cuts)} pieces, {sum(c[1] - c[0] for c in cuts):.0f} of {len(x) / SR:.0f} s, {sum(len(p['words']) for p in result)} words; not in today's cutting: "
          f"{len(new)} pieces, {sum(p['end'] - p['start'] for p in new):.0f} s, {sum(len(p['words']) for p in new)} words ({time.time() - began:.0f} s)", flush=True)
    if name == "voices":
        for least in (0, 0.25, 1):
            gaps = beyond(turns, today, least)
            print(f"  the speaker model hears somebody and Silero doesn't: {len(gaps)} stretches of {least} s or more, {sum(e - s for s, e in gaps):.0f} s")


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    what, *names = sys.argv[1:]
    half = next((n for n in names if n in ("locked", "fresh")), "practice")
    names = [n for n in names if n != half]
    calls = [line.split("\t")[:3] for f in ("split.tsv", "fresh.tsv") for line in (tr.SET / f).read_text(encoding="utf-8").splitlines()[1:]]
    if what == "recount":
        ids = {nr: call for nr, call, _ in calls}
        with Pool(4) as pool:
            pool.map(recount, [(f, ids[f.stem.split("-")[0]]) for f in tr.SET.glob("cuts*/*/*.json") if not f.stem.endswith("-noise")])
        return
    if what == "own":
        for name in names:
            own(name)
        return
    if what == "run":
        with Pool(tr.JOBS) as pool:
            for name in names:
                began = time.time()
                pool.map(one, [(name, nr, call, v) for nr, call, h in calls if h == half for v in VERSIONS if (name, v) != ("true", "noise")], chunksize=1)
                print(f"{name}: {time.time() - began:.0f} s", flush=True)
    table([nr for nr, _, h in calls if h == half])


if __name__ == "__main__":
    main()
