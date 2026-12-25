#!/usr/bin/env python3
"""Blind scoring of conversation summaries against an answer key (decisions 955-964).

  judge.py pack  <test folder> <key.json> <packets folder> <name=folder> [name=folder ...] [--ids 02,03] [--size 3]
  judge.py plant <test folder> <key.json> <summaries folder> <out folder>
  judge.py score <key.json> <packets folder>

pack:  packet-1.md, packet-2.md ... for the judges: what was really said, the points, and every variant's summary under a
       random letter. Which letter is which stands in letters.json: the judge must not open it.
       A judge writes packet-N.json: {"02": {"K": {"points": {"1": 1, "2": 0.5}, "wrong": [{"kind": "amount", "quote": "..."}]}}}
plant: copies summaries and puts two of the key's false statements ("traps") in each; planted.json says which.
score: per variant: points out of 100 (must counts twice, should once, nice not), wrong statements, serious ones.
"""
import argparse, json, random, re, statistics
from pathlib import Path

RULES = """You score English summaries of a Hindi phone call against what was really said. You don't know who wrote them. Be strict and even-handed.
For each call and each letter:
- "points": for every numbered point 1 (the summary says it, any wording), 0.5 (partly, or vaguely) or 0 (missing or said wrongly).
  "Speaker 1/2" in a summary may be swapped or be A or B: go by who does what. Persons mixed up = said wrongly.
- "wrong": every statement in the summary that the call contradicts or that nothing in the call supports. One entry per wrong statement:
  {"kind": "amount" | "person" | "promise" | "other", "quote": "<at most 12 words from the summary>"}.
  amount = a wrong number, price, date, time or quantity, or one given to the wrong thing. person = the wrong person does, says or wants it.
  promise = something agreed, planned or refused that wasn't, or the other way round. other = any other false statement.
  A true statement that isn't among the points is NOT wrong. "Not clear" is not wrong. A statement marked "probably" or "seems" is wrong
  only if the call contradicts it. Being vague or missing something is not wrong.
  Check every sentence of every summary against the call, line by line, especially numbers and who does what.
"""


def pack(a):
    key = {k["nr"]: k for k in json.load(open(a.key, encoding="utf8"))}
    ids = a.ids.split(",") if a.ids else sorted(key)
    out = Path(a.packets)
    out.mkdir(parents=True, exist_ok=True)
    sources = [s.split("=", 1) for s in a.sources]
    rnd = random.Random(str(out))
    letters = {}
    for n, start in enumerate(range(0, len(ids), a.size), 1):
        text = [RULES, f"Write your answer to packet-{n}.json next to this file, for calls {', '.join(ids[start:start + a.size])}.\n"]
        for nr in ids[start:start + a.size]:
            text.append(f"\n# Call {nr}\n\n## What was really said\n" + (Path(a.test) / "true" / f"{nr}.txt").read_text("utf8").strip())
            text.append("\n## Points")
            text += [f"{p['id']}. {p['text']}" + (f" (or: {p['other']})" if p.get("other") else "") for p in key[nr]["points"]]
            codes = rnd.sample("BCDFGHJKLMNPQRSTVWXZ", len(sources))
            letters[nr] = dict(zip(codes, (s[0] for s in sources)))
            for code, (name, folder) in sorted(zip(codes, sources)):
                body = (Path(folder) / f"{nr}.txt").read_text("utf8").strip() or "(empty)"
                text.append(f"\n## Summary {code}\n{body}")
        (out / f"packet-{n}.md").write_text("\n".join(text) + "\n", "utf8")
    (out / "letters.json").write_text(json.dumps(letters, indent=1), "utf8")
    print(f"{n} packets, {len(ids)} calls, {len(sources)} summaries each")


def plant(a):
    rnd = random.Random(7)
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    planted = {}
    for k in json.load(open(a.key, encoding="utf8")):
        f = Path(a.summaries) / f"{k['nr']}.txt"
        if not f.exists():
            continue
        lines = f.read_text("utf8").strip().splitlines()
        planted[k["nr"]] = rnd.sample(k["traps"], 2)
        for trap in planted[k["nr"]]:
            said = re.sub(r"\bA\b", "Speaker 1", re.sub(r"\bB\b", "Speaker 2", trap))
            first = next((i for i, l in enumerate(lines) if l.startswith("- ")), len(lines))
            lines.insert(rnd.randint(first, len(lines)), "- " + said)
        (out / f.name).write_text("\n".join(lines) + "\n", "utf8")
    (out / "planted.json").write_text(json.dumps(planted, indent=1), "utf8")
    print(f"{len(planted)} summaries with 2 false statements each")


def score(a):
    key = {k["nr"]: k for k in json.load(open(a.key, encoding="utf8"))}
    folder = Path(a.packets)
    letters = json.load(open(folder / "letters.json", encoding="utf8"))
    rows = {}
    for f in sorted(folder.glob("packet-*.json")):
        for nr, by in json.load(open(f, encoding="utf8")).items():
            missing = set(letters[nr]) - set(by)
            if missing:
                print(f"call {nr}: no score for {sorted(missing)}")
            for code, s in by.items():
                got = total = 0
                for p in key[nr]["points"]:
                    w = {"must": 2, "should": 1, "nice": 0}[p["weight"]]
                    if w and str(p["id"]) not in s["points"]:
                        print(f"call {nr} {code}: point {p['id']} not scored")
                    got += w * float(s["points"].get(str(p["id"]), 0))
                    total += w
                kinds = [w["kind"] for w in s["wrong"]]
                rows.setdefault(letters[nr][code], {})[nr] = (got, total, len(kinds), sum(k != "other" for k in kinds))
    skipped = sorted(set(letters) - {nr for r in rows.values() for nr in r})
    if skipped:
        print(f"NOT SCORED AT ALL: calls {', '.join(skipped)}")
    print("variant\tcalls\tpoints\tmedian\twrong\tserious (amount, person, promise)")
    for name, r in rows.items():
        v = list(r.values())
        print(f"{name}\t{len(v)}\t{100 * sum(x[0] for x in v) / sum(x[1] for x in v):.1f}\t"
              f"{statistics.median(100 * x[0] / x[1] for x in v):.0f}\t{sum(x[2] for x in v)}\t{sum(x[3] for x in v)}")
    (folder / "scores.json").write_text(json.dumps(rows, indent=1), "utf8")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(required=True)
    s = sub.add_parser("pack"); s.set_defaults(run=pack)
    for x in ("test", "key", "packets"): s.add_argument(x)
    s.add_argument("sources", nargs="+"); s.add_argument("--ids"); s.add_argument("--size", type=int, default=6)
    s = sub.add_parser("plant"); s.set_defaults(run=plant)
    for x in ("test", "key", "summaries", "out"): s.add_argument(x)
    s = sub.add_parser("score"); s.set_defaults(run=score)
    for x in ("key", "packets"): s.add_argument(x)
    a = p.parse_args()
    a.run(a)


if __name__ == "__main__":
    main()
