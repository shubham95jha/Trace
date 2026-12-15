#!/usr/bin/env python3
"""Line up AskTestBench answers with the test set, and count graded misses by cause (decisions 490-499).

    python scripts/ask-lab/score_ask.py table  <testset.json> <out.jsonl> [<labels.json>]  > review.md
    python scripts/ask-lab/score_ask.py counts <testset.json> <labels.json> [<out.jsonl> ...]
    python scripts/ask-lab/score_ask.py retrieval <testset.json> <out.jsonl> [...]

table:  one block per question: what was retrieved (expected notes found?), what was cited, the answer, and
        automatic hints (key facts present, "couldn't find" said). Holds the user's notes: write it under
        local-audio/, never into git.
retrieval: per output file, how often an expected note was read at all, and how often the PIECE holding the
        answer was read (the question's "evidence" text appears in what Gemma was given). Needs the source text,
        which every AskTestBench record carries (the retrieve variants make it without the model, in seconds).
counts: the human grades in labels.json -> right / partial / wrong, and the misses by cause and by kind of
        question. labels.json: {"q05": {"grade": "wrong", "cause": "retrieval", "note": "..."}, ...}

Causes (the brief's five, plus "none" for a right answer):
  retrieval   the note with the answer wasn't among the notes Gemma read
  misread     Gemma read the right note and still answered wrong
  transcript  the note itself is wrong (speech or OCR error), so no reader could answer right
  many_notes  needs many notes, counting or arithmetic
  filter      needs a date, type or person filter that Ask doesn't apply
Standard library only.
"""
import json
import sys
from collections import Counter
from pathlib import Path

CAUSES = ("retrieval", "misread", "transcript", "many_notes", "filter")
NOT_FOUND_MARKERS = ("couldn't find", "could not find", "couldn’t find")


def load_jsonl(path):
    return [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines() if line.strip()]


def fact_present(fact: str, text: str) -> bool:
    """'5,900|5900' -> either alternative appears (case-insensitive)."""
    t = (text or "").lower()
    return any(alt.strip().lower() in t for alt in fact.split("|") if alt.strip())


def said_not_found(record: dict) -> bool:
    if record.get("gate"):
        return True
    if record.get("not_found"):
        return True
    shown = (record.get("shown") or "").lower()
    return any(m in shown for m in NOT_FOUND_MARKERS)


def hints(question: dict, record: dict) -> dict:
    expected = set(question.get("expected_notes", []))
    sources = [s["noteId"] for s in record.get("sources", [])]
    cited = record.get("cited") or []
    facts = question.get("key_facts", [])
    present = [f for f in facts if fact_present(f, record.get("shown"))]
    nf = said_not_found(record)
    answerable = bool(expected) and "notfound" not in question.get("kinds", [])
    return {
        "expected_found": sorted(expected & set(sources)),
        "expected_missing": sorted(expected - set(sources)),
        "cited_expected": sorted(expected & set(cited)),
        "facts_present": f"{len(present)}/{len(facts)}",
        "not_found": nf,
        # A first guess only; labels.json (a human) decides.
        "auto": ("right" if nf else "wrong") if not answerable else ("wrong" if nf else ("right" if len(present) == len(facts) else "partial")),
    }


def evidence_found(question: dict, record: dict):
    """True/False if the answer's text is among the pieces Gemma read; None when the question has no evidence."""
    evidence = question.get("evidence")
    if not evidence:
        return None
    texts = " \n ".join(s.get("text", "") for s in record.get("sources", [])).lower()
    return all(any(alt.strip().lower() in texts for alt in e.split("|") if alt.strip()) for e in evidence)


def retrieval(testset, records):
    by_id = {r["id"]: r for r in records}
    rows = [(q, by_id[q["id"]]) for q in testset["questions"] if q["id"] in by_id and q.get("expected_notes")]
    note_hit = [q["id"] for q, r in rows if set(q["expected_notes"]) & {s["noteId"] for s in r.get("sources", [])}]
    with_evidence = [(q, r) for q, r in rows if q.get("evidence")]
    piece_hit = [q["id"] for q, r in with_evidence if evidence_found(q, r)]
    note_only = [q["id"] for q, r in with_evidence if q["id"] in note_hit and q["id"] not in piece_hit]
    lines = [
        f"an expected note among the sources: {len(note_hit)}/{len(rows)}",
        f"the piece with the answer among the sources: {len(piece_hit)}/{len(with_evidence)}",
        f"  note read but not the right piece: {', '.join(note_only) or '-'}",
        f"  note not read at all: {', '.join(q['id'] for q, _ in with_evidence if q['id'] not in note_hit) or '-'}",
    ]
    return "\n".join(lines)


def table(testset, records, labels=None):
    by_id = {r["id"]: r for r in records}
    out = []
    for q in testset["questions"]:
        r = by_id.get(q["id"])
        if r is None:
            continue
        h = hints(q, r)
        lab = (labels or {}).get(q["id"], {})
        out.append(f"### {q['id']} [{', '.join(q['kinds'])}] {q['question']}")
        out.append(f"- expected: {q['answer']}  (notes {q['expected_notes']})")
        out.append(f"- read: {[s['noteId'] for s in r.get('sources', [])]}  expected found {h['expected_found']} missing {h['expected_missing']}; cited {r.get('cited')}")
        out.append(f"- keywords {r.get('keywords')}; vector top {r.get('vector_notes')}")
        out.append(f"- answer: {(r.get('shown') or '').strip()}")
        extra = []
        if r.get("unverified"):
            extra.append(f"unverified numbers {r['unverified']}")
        if r.get("repaired"):
            extra.append(f"repaired {r['repaired']}")
        if r.get("error"):
            extra.append(f"ERROR {r['error']}")
        ev = evidence_found(q, r)
        if ev is not None:
            extra.append(f"answer piece read: {ev}")
        out.append(f"- auto: {h['auto']} (facts {h['facts_present']}, not-found {h['not_found']}){'; ' + '; '.join(extra) if extra else ''}")
        if lab:
            out.append(f"- GRADE: {lab.get('grade')} / {lab.get('cause')} {lab.get('note', '')}")
        if r.get("ms"):
            out.append(f"- {r.get('prefill_tokens')} prompt tokens, {r.get('decode_tokens')} answer tokens, {r['ms'] / 1000:.0f} s on the PC")
        out.append("")
    return "\n".join(out)


def counts(testset, labels):
    questions = {q["id"]: q for q in testset["questions"]}
    graded = {k: v for k, v in labels.items() if k in questions}
    grades = Counter(v["grade"] for v in graded.values())
    misses = {k: v for k, v in graded.items() if v["grade"] != "right"}
    causes = Counter(v.get("cause") for v in misses.values())
    lines = [f"graded {len(graded)}: " + ", ".join(f"{g} {grades[g]}" for g in ("right", "partial", "wrong"))]
    lines.append(f"misses {len(misses)} by cause: " + ", ".join(f"{c} {causes[c]}" for c in CAUSES if causes[c]))
    other = [c for c in causes if c not in CAUSES]
    if other:
        lines.append(f"  unknown causes: {other}")
    kinds = Counter()
    kind_right = Counter()
    for k, v in graded.items():
        for kind in questions[k]["kinds"]:
            kinds[kind] += 1
            kind_right[kind] += v["grade"] == "right"
    lines.append("right by kind: " + ", ".join(f"{k} {kind_right[k]}/{kinds[k]}" for k in sorted(kinds)))
    return "\n".join(lines)


def main(argv):
    if len(argv) < 4 or argv[1] not in ("table", "counts", "retrieval"):
        print(__doc__)
        return 2
    testset = json.loads(Path(argv[2]).read_text(encoding="utf-8"))
    if argv[1] == "retrieval":
        for out in argv[3:]:
            print(f"{Path(out).name}:")
            print(retrieval(testset, load_jsonl(out)))
    elif argv[1] == "table":
        labels = json.loads(Path(argv[4]).read_text(encoding="utf-8")) if len(argv) > 4 else None
        print(table(testset, load_jsonl(argv[3]), labels))
    else:
        print(counts(testset, json.loads(Path(argv[3]).read_text(encoding="utf-8"))))
    return 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")  # answers can hold Devanagari; the Windows console default can't
    sys.exit(main(sys.argv))
