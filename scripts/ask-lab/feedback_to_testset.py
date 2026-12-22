#!/usr/bin/env python3
"""Turn your 👎 answer ratings into new Ask bench questions (decision 585, roadmap 3.1).

Reads the ratings that `scripts/review-sync.py pull` (or `feedback`) copied into local-audio/feedback/<date>/
and adds each 👎 that has a right answer to a private test set in the same format as
local-audio/ask-testset-2026-12/testset.json, so `asktest` runs them like the 45 questions.

    python scripts/ask-lab/feedback_to_testset.py <testset-out.json> <feedback.jsonl> [<feedback.jsonl> ...] [--with-up]

- Only Ask ratings become questions (General chat answers come from Gemma's own knowledge, not your notes).
- The newest rating of each answer counts; a question already in the output file (same words, any case) is skipped,
  so running it again after every pull only adds new ones. Ids go on from the last one ("f001", "f002" …).
- Each question keeps the time it was asked as its own "now": "aaj kya karna hai" means that day.
- "answer" is what you typed. "expected_notes" starts as the notes Ask read (a guess, flagged needs_review: the
  right note may not be among them). key_facts start empty: fill both in before grading by key facts.
- --with-up also adds each 👍 Ask answer as a question whose expected answer is the one Ask gave: a check that a
  later change doesn't break it.

The files hold your questions and answers: keep input and output under local-audio/ (gitignored), never in git.
Standard library only.
"""
import argparse
import datetime
import json
import re
import sys
from pathlib import Path

IST = datetime.timezone(datetime.timedelta(hours=5, minutes=30))


def latest(lines):
    """The newest line per answer id; ratings taken back (NONE) and unreadable lines dropped."""
    out = {}
    for line in lines:
        try:
            e = json.loads(line)
        except ValueError:
            continue
        if not isinstance(e, dict) or "id" not in e or "rating" not in e:
            continue
        if e["id"] in out and out[e["id"]].get("time", 0) > e.get("time", 0):
            continue  # an older copy from an earlier pull
        out[e["id"]] = e
    return [e for e in out.values() if e["rating"] != "NONE"]


def normalized(question):
    return re.sub(r"\s+", " ", question.strip().lower())


def to_question(e, qid):
    """One rating as a test-set question, or None if it isn't one."""
    if e.get("screen") != "ASK":
        return None
    up = e["rating"] == "UP"
    right = (e.get("rightAnswer") or "").strip()
    if not up and not right:
        return None
    asked = datetime.datetime.fromtimestamp(e["time"] / 1000, IST)
    return {
        "id": qid,
        "question": e["question"],
        "kinds": ["feedback", "thumbs-up" if up else "thumbs-down", e.get("path") or "gemma"],
        "now": asked.isoformat(timespec="seconds"),
        "expected_notes": (e.get("cited") or e.get("read") or []) if up else (e.get("read") or []),
        "answer": e["answer"] if up else right,
        "key_facts": [],
        "evidence": [],
        "needs_review": True,
        "from_feedback": {"id": e["id"], "app": e.get("app", ""), "path": e.get("path"), "trace_answer": e["answer"]},
    }


def merge(testset, ratings, with_up=False):
    """Adds new questions to [testset] (a dict with "questions"); returns how many were added."""
    questions = testset.setdefault("questions", [])
    seen = {normalized(q["question"]) for q in questions}
    numbers = [int(m.group(1)) for q in questions for m in [re.fullmatch(r"f(\d+)", q.get("id", ""))] if m]
    n = max(numbers, default=0)
    added = 0
    for e in sorted(ratings, key=lambda r: r.get("time", 0)):
        if e["rating"] == "UP" and not with_up:
            continue
        if normalized(e.get("question", "")) in seen:
            continue
        q = to_question(e, f"f{n + 1:03d}")
        if q is None:
            continue
        n += 1
        questions.append(q)
        seen.add(normalized(q["question"]))
        added += 1
    return added


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("out", help="test set to create or add to (JSON)")
    parser.add_argument("feedback", nargs="+", help="feedback.jsonl files from review-sync.py")
    parser.add_argument("--with-up", action="store_true", help="also add 👍 answers as keep-it-right questions")
    args = parser.parse_args(argv)
    lines = []
    for f in args.feedback:
        lines += Path(f).read_text(encoding="utf-8").splitlines()
    ratings = latest(lines)
    out = Path(args.out)
    testset = json.loads(out.read_text(encoding="utf-8")) if out.exists() else {
        "about": "Ask questions from your own 👎 / 👍 ratings (decision 585). PRIVATE: never commit. Each question has "
                 "its own 'now' (when it was asked); check expected_notes and add key_facts before grading.",
        "questions": [],
    }
    added = merge(testset, ratings, args.with_up)
    out.write_text(json.dumps(testset, ensure_ascii=False, indent=1), encoding="utf-8")
    down = sum(1 for e in ratings if e["rating"] == "DOWN")
    print(f"{len(ratings)} ratings ({down} 👎); {added} new questions; {len(testset['questions'])} in {out}")
    return 0


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    sys.exit(main())
