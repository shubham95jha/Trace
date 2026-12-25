"""Training pieces as Trace hears a conversation: two people in one sound, with their short replies (decision 973).

    python -I scripts/public-hindi/mixed.py <segments.jsonl> <new.jsonl> [hours=1.5] [talk=0.5] [joined=0.5] [noise=0.04] [seed=1]

manifest.py's stretches hold one person each, and train.py leaves out what is shorter than a second: every fourth stretch of a
conversation, the short "haan" and "ji". In the app both people are in one piece, and there the model drops many words. So this makes:
  calls   both sides of a call laid over each other, one a little louder or quieter, cut at pauses, the words of both in the order they
          begin, also where both talk at once (times.py knows when; run it first, its folder word-times/ is next to <segments.jsonl>)
  joined  a stretch of free speech, then a short reply of somebody else, and so on, one after the other
  noise   a noise without any words, so that the model learns to write nothing: trained without them, it wrote more into noise than before
Only calls and speakers that are in <segments.jsonl> are used, so whoever was held out there stays out here too.

hours: how much to write (0 = all there is); talk: the share of it that is calls (calls with only one side in the list fill up what is missing); joined: of the free speech, the share made into such pieces;
noise: how much of it comes on top.
A row is as in manifest.py, plus "parts": [[wav, start, end, at, dB], ...], put together by train.py; "even": first bring the parts to one
loudness. <new.jsonl> has to be in the same folder as <segments.jsonl>: the recordings' names start there.
"""
import json
import sys
from collections import Counter, defaultdict
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from pieces import clean  # noqa: E402

LONGEST = 15.0  # s; train.py takes up to 16
PAUSE = 0.4  # s between two words; the app cuts after 0.3 s of silence, and a word's last sound comes after the end times.py gives it


def cut(words):
    """Words (start, end, person, word), by start, in pieces of at most LONGEST: at pauses, and in talk without a pause at its widest gap."""
    todo, out = [words], []
    while todo:
        ws = todo.pop()
        if not ws:
            continue
        ends = np.maximum.accumulate([w[1] for w in ws])
        gaps = np.array([b[0] - e for b, e in zip(ws[1:], ends)])
        if len(gaps) and gaps.max() >= PAUSE or ends[-1] - ws[0][0] > LONGEST - 0.4:
            if not len(gaps) or gaps.max() < 0.04:
                continue  # nobody ever stops: left out
            k = int(np.argmax(gaps)) + 1
            todo += [ws[:k], ws[k:]]
        else:
            out.append(ws)
    return sorted(out, key=lambda ws: ws[0][0])


def call(folder, name, rng):
    """The pieces of one call."""
    words, unclear = [], []
    for who in (0, 1):
        for s, e, _, ws in json.loads((folder / "word-times" / f"{name.rsplit('/', 1)[-1]}_{who}.json").read_text(encoding="utf-8")):
            if ws is None:
                unclear.append((s, e))
            else:
                words += [(a, b, who, w) for w, a, b in ws]
    joined, gap = [], 0.0
    for ws in cut(sorted(words)):
        if joined and ws[0][0] - max(w[1] for w in joined[-1]) < gap and max(w[1] for w in ws) - joined[-1][0][0] <= LONGEST - 0.4:
            joined[-1] += ws
        else:
            joined.append(list(ws))
            gap = float(rng.choice([0.0, 1.2]))  # as the app cuts, or on across a pause: more changes of speaker in a piece
    for i, ws in enumerate(joined):
        end = max(w[1] for w in ws)
        before = max(w[1] for w in joined[i - 1]) if i else -1.0
        after = joined[i + 1][0][0] if i + 1 < len(joined) else end + 1
        s, e = max(0.0, ws[0][0] - min(0.2, (ws[0][0] - before) / 2)), end + min(0.2, (after - end) / 2)
        if any(a < e and s < b for a, b in unclear):
            continue
        louder = float(rng.uniform(-6, 6)) / 2
        yield dict(start=0.0, end=round(e - s, 3), text=" ".join(w[3] for w in ws), kind="conversation", people=len({w[2] for w in ws}), wav=f"{name}_0.wav",
                   speaker="two", parts=[[f"{name}_{who}.wav", round(s, 3), round(e, 3), 0.0, round(d, 1)] for who, d in ((0, louder), (1, -louder))])


def chain(first, replies, more, rng):
    """A made-up conversation: one stretch of free speech, a short reply of somebody else, the first person again, until the piece is full."""
    other = replies[list(replies)[int(rng.integers(len(replies)))]]
    voices = (more.get(first["speaker"]) or [first]), other
    db, parts, texts, at, r = rng.uniform(-10, 0, 2), [], [], 0.0, first
    while True:
        secs, who = r["end"] - r["start"], len(parts) % 2
        parts.append([r["wav"], r["start"], r["end"], round(at, 3), round(float(db[who]), 1)])
        texts.append(clean(r["text"]))
        at += secs + float(rng.uniform(0.0, 0.4))
        pool = voices[1 - who]
        r = pool[int(rng.integers(len(pool)))]
        if at + r["end"] - r["start"] > LONGEST or len(parts) == 6 or r is first:
            break
    end = max(p[3] + p[2] - p[1] for p in parts)
    return dict(start=0.0, end=round(end, 3), text=" ".join(texts), kind="free", people=min(2, len(parts)), wav=parts[0][0], speaker="two", even=True, parts=parts)


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    src, out = Path(sys.argv[1]), Path(sys.argv[2])
    kw = dict(dict(hours=1.5, talk=0.5, joined=0.5, noise=0.04, seed=1), **{k: float(v) for k, v in (a.split("=", 1) for a in sys.argv[3:])})
    assert src.resolve().parent == out.resolve().parent, "the new list has to be next to the old one"
    rng, rows = np.random.default_rng(int(kw["seed"])), [json.loads(x) for x in src.read_text(encoding="utf-8").splitlines()]
    sides = defaultdict(set)
    for r in rows:
        if r["kind"] == "conversation":
            sides[r["wav"][:-6]].add(r["wav"])  # ..._0.wav and ..._1.wav
    calls = sorted(name for name, v in sides.items() if len(v) == 2)
    talk = [p for name in calls for p in call(src.parent, name, rng)]
    length = lambda r: r["end"] - r["start"]
    said = [r for r in rows if clean(r["text"])]
    alone = [r for r in said if r["kind"] == "conversation" and len(sides[r["wav"][:-6]]) == 1]
    free = [r for r in said if r["kind"] == "free" and 1 <= length(r) <= LONGEST]
    replies, more = defaultdict(list), defaultdict(list)
    for r in said:
        if r["kind"] == "conversation" and 0.3 <= length(r) <= 1.5:
            replies[r["speaker"]].append(r)
        if r["kind"] == "free" and 1 <= length(r) <= 6:
            more[r["speaker"]].append(r)

    def take(pool, seconds):
        got, total = [], 0.0
        for i in rng.permutation(len(pool)):
            if seconds and total >= seconds:
                break
            got.append(pool[i])
            total += length(pool[i])
        return got

    want = kw["hours"] * 3600
    enough = want and sum(map(length, talk)) >= want * kw["talk"]
    picked = take(talk + ([] if enough else alone), want * kw["talk"])
    if want:
        half = want * (1 - kw["talk"])
        chains = []
        while sum(map(length, chains)) < half * kw["joined"]:
            chains.append(chain(free[int(rng.integers(len(free)))], replies, more, rng))
        rest = take(free, half * (1 - kw["joined"]))
    else:
        order = rng.permutation(len(free))
        share = int(len(free) * kw["joined"])
        chains, rest = [chain(free[i], replies, more, rng) for i in order[:share]], [free[i] for i in order[share:]]
    done, noises = picked + chains + rest, []
    while sum(map(length, noises)) < sum(map(length, done)) * kw["noise"]:
        noises.append(dict(wav="", start=0.0, end=round(float(rng.uniform(1, 12)), 2), text="", speaker="nobody", kind="noise", people=0))
    done += noises
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        for r in done:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    for name, part in (("calls", picked), ("joined", chains), ("free", rest), ("noise", noises)):
        n = Counter(r.get("people", 1) for r in part)
        print(f"{name}: {len(part)} pieces, {sum(map(length, part)) / 3600:.2f} h, {sum(map(length, part)) / max(1, len(part)):.1f} s each, "
              f"{sum(len(clean(r['text']).split()) for r in part)} words; people in a piece: {dict(sorted(n.items()))}")
    print(f"{len(calls)} calls with both sides, {sum(map(length, talk)) / 3600:.1f} h of pieces from them")


if __name__ == "__main__":
    main()
