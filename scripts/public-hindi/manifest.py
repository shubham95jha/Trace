"""Turns unpacked IndicVoices recordings into a test set or into training stretches (decisions 940-954).

    python -I scripts/public-hindi/manifest.py test  <set folder> <unpacked folder valid-v1> [<valid-v2> ...]
    python -I scripts/public-hindi/manifest.py train <unpacked folder> <segments.jsonl> exclude=<set folder>[,<set folder>] [calls=<file>]
    python -I scripts/public-hindi/manifest.py count <unpacked folder>

The transcript used is `normalized` (standard spelling). English words are written in Devanagari with the English after
them, "डांस [dance]": the bracket is dropped, and the word is noted as English. A stretch with unclear speech is left out
of the reference and silenced in the test audio. Test: speakers are split into a practice and a locked half by a hash of
the call they belong to, so both sides of a call, and all of a speaker's recordings, land in the same half.
Training leaves out every speaker and every call of the sets named in exclude, and with calls= (one call per line) every
recording of the people in those calls: whole conversations kept for tests with two voices and for summaries.
"""
import ast
import json
import re
import sys
import wave
import zlib
from collections import defaultdict
from pathlib import Path

import numpy as np

KINDS = {"Conversation": "conversation", "Extempore": "free", "Read": "read"}
UNCLEAR = re.compile(r"<\s*(unintelligible|talking|music|singing|speech|babble)[^>]*>|\[\s*unintelligible", re.I)
NO_REFERENCE = re.compile(r"[0-9]")


def pieces(info):
    v = info["normalized"] or info["verbatim"]
    return ast.literal_eval(v) if isinstance(v, str) else v  # literals only: nothing in it can run


def recordings(folder):
    for f in sorted(Path(folder).glob("*.json")):
        info = json.loads(f.read_text(encoding="utf-8"))
        wav = f.with_suffix(".wav")
        if wav.exists() and info.get("scenario") in KINDS:
            stem = f.stem.split("__")[-1]
            yield dict(id=f.stem, wav=wav, call=stem.rsplit("_", 1)[0], speaker=info["speaker_id"], kind=KINDS[info["scenario"]],
                       task=info["task_name"], pieces=sorted(pieces(info), key=lambda p: float(p["start"])))


def rate(wav):
    with wave.open(str(wav), "rb") as w:
        return w.getframerate(), w.getnchannels(), w.getnframes() / w.getframerate()


def count(folder):
    n, said, whole, people, rates = defaultdict(int), defaultdict(float), defaultdict(float), defaultdict(set), defaultdict(set)
    for r in recordings(folder):
        k = (r["id"].split("__")[0] if "__" in r["id"] else "", r["kind"])
        hz, ch, secs = rate(r["wav"])
        n[k] += 1
        said[k] += sum(float(p["end"]) - float(p["start"]) for p in r["pieces"]) / 60
        whole[k] += secs / 60
        people[k].add(r["speaker"])
        rates[k].add((hz, ch))
    for k in sorted(n):
        print(*k, f"{n[k]} recordings, {len(people[k])} speakers, {said[k]:.0f} min of speech in {whole[k]:.0f} min", sorted(rates[k]))


def halves(rows):
    """Groups joined by a shared call or speaker; each whole group goes to one half."""
    parent = {}

    def top(x):
        while parent.setdefault(x, x) != x:
            x = parent[x]
        return x
    for r in rows:
        parent[top("c" + r["call"])] = top("s" + r["speaker"])
    group = defaultdict(list)
    for r in rows:
        group[top("c" + r["call"])].append("s" + r["speaker"])
    name = {g: min(m) for g, m in group.items()}
    return {r["id"]: "practice" if zlib.crc32(name[top("c" + r["call"])].encode()) % 2 else "locked" for r in rows}


def test(out, *folders):
    """All versions in one go, so a speaker who is in two of them still lands in one half."""
    from concurrent.futures import ThreadPoolExecutor
    from harder import SR, load
    out = Path(out)
    (out / "audio").mkdir(parents=True, exist_ok=True)
    rows = []
    for f in folders:
        version = Path(f).name.split("-")[-1]
        rows += [dict(r, id=f"{version}-{r['id'].split('__')[-1]}", version=version) for r in recordings(f)]
    split = halves(rows)

    def one(r):
        x, spans = load(r["wav"]).copy(), []
        for p in r["pieces"]:
            s, e = float(p["start"]), float(p["end"])
            if UNCLEAR.search(p["text"]) or NO_REFERENCE.search(p["text"]):
                x[int(s * SR): int(e * SR)] = 0
            else:
                spans.append([round(s, 2), round(e, 2), p["text"]])
        name = f"audio/{r['id']}.wav"
        with wave.open(str(out / name), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes((x * 32767).astype(np.int16).tobytes())
        return json.dumps(dict(id=r["id"], wav=name, speaker=r["speaker"], call=r["call"], kind=r["kind"], version=r["version"], split=split[r["id"]],
                               left_out=len(r["pieces"]) - len(spans), text=" ".join(t for _, _, t in spans), pieces=spans), ensure_ascii=False)
    with ThreadPoolExecutor(4) as pool:
        lines = list(pool.map(one, rows))
    (out / "manifest.jsonl").write_text("\n".join(lines) + "\n", encoding="utf-8")
    kept = [json.loads(line) for line in lines]
    for half in ("practice", "locked"):
        mine = [r for r in kept if r["split"] == half]
        print(half, len(mine), "recordings,", len({r["speaker"] for r in mine}), "speakers,",
              {k: round(sum(e - s for r in mine if r["kind"] == k for s, e, _ in r["pieces"]) / 60) for k in KINDS.values()}, "min of speech")
    print(sum(r["left_out"] for r in kept), "unclear stretches left out of", sum(len(r["pieces"]) + r["left_out"] for r in kept))


def train(folder, out, exclude, calls=""):
    gone = {x for f in exclude.split(",") for line in (Path(f) / "manifest.jsonl").read_text(encoding="utf-8").splitlines()
            for x in (json.loads(line)["speaker"], json.loads(line)["call"])}
    every = list(recordings(folder))
    if calls:
        held = {line.strip().rsplit("__", 1)[-1] for line in Path(calls).read_text(encoding="utf-8").splitlines() if line.strip() and not line.startswith("#")}
        sides = [r for r in every if r["call"] in held]
        assert {r["call"] for r in sides} == held, f"{len(held - {r['call'] for r in sides})} calls not found"
        gone |= held | {r["speaker"] for r in sides}
        print(f"{len(held)} calls held out: {len(sides)} sides, {len({r['speaker'] for r in sides})} speakers")
    n, secs, skipped = 0, 0.0, 0
    with open(out, "w", encoding="utf-8") as f:
        for r in every:
            if r["speaker"] in gone or r["call"] in gone:
                skipped += 1
                continue
            for p in r["pieces"]:
                if UNCLEAR.search(p["text"]):
                    continue
                f.write(json.dumps(dict(wav=str(r["wav"].resolve().relative_to(Path(out).resolve().parent)).replace("\\", "/"), start=float(p["start"]),
                                        end=float(p["end"]), text=p["text"], speaker=r["speaker"], kind=r["kind"]), ensure_ascii=False) + "\n")
                n, secs = n + 1, secs + float(p["end"]) - float(p["start"])
    print(f"{n} stretches, {secs / 3600:.1f} h; {skipped} recordings of test or held-out speakers left out")


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    args = [a for a in sys.argv[1:] if "=" not in a]
    kw = dict(a.split("=", 1) for a in sys.argv[1:] if "=" in a)
    {"test": test, "train": train, "count": count}[args[0]](*args[1:], **kw)


if __name__ == "__main__":
    main()
