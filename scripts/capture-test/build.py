#!/usr/bin/env python3
"""Capture test, step 1 (decisions 710-719): the synthetic set -> the PC bench's input files.

    python scripts/capture-test/build.py <out-folder> [--grow N]

--grow N adds N everyday distractor notes (distractors.py: walks, meals, films, other errands; seeded, so the
same N always gives the same notes, ids after the real ones). They hold none of the answers but share words
and people with them, the way a year of notes would. The capture test reports both sizes.

Writes into <out-folder>:
  export.json   the notes in export_db.py's format (ids 1..N in captures.json order), with titles, the
                images' text joined like NoteImages.combinedText, and the Tasks table ("tasks"). "chunks" stays
                empty until the bench's `captureindex` fills it.
  testset.json  the questions in asktest's format; expected_notes = the note ids (tasks are not notes).
  keys.json     capture key -> {id, kind} for the scorer.

Everything here is invented, so the output may live anywhere; local-audio/capture-test-<date>/ keeps it beside
the other bench runs. Standard library only.
"""
import datetime
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
IST = datetime.timezone(datetime.timedelta(hours=5, minutes=30))


def ms(at):
    return int(datetime.datetime.fromisoformat(at).replace(tzinfo=IST).timestamp() * 1000)


def combined_text(images):
    """NoteImages.combinedText: one image's text alone; several as "Image 1: …" blocks."""
    texts = [t.strip() for t in images if t and t.strip()]
    if not texts:
        return None
    if len(images) == 1:
        return texts[0]
    return "\n\n".join(f"Image {i + 1}: {t}" for i, t in enumerate(images) if t and t.strip())


def build(captures, questions, grow=0):
    keys = {}
    notes = []
    for i, n in enumerate(captures["notes"], start=1):
        keys[n["key"]] = {"id": i, "kind": n["kind"], "table": "notes"}
        notes.append({
            "id": i, "text": n["text"], "createdAt": ms(n["at"]), "type": n["type"],
            "summary": n.get("summary"), "imageText": combined_text(n.get("images") or []),
            "transcriptPending": False, "language": n.get("language"), "title": n.get("title"),
        })
    if grow:
        from distractors import distractors
        for d in distractors(grow):
            notes.append({"id": len(notes) + 1, "text": d["text"], "createdAt": ms(d["at"]), "type": d["type"],
                          "summary": d.get("summary"), "imageText": None, "transcriptPending": False,
                          "language": "hi" if d["type"] == "CONVERSATION" else None, "title": d.get("title")})
    tasks = []
    for i, t in enumerate(captures["tasks"], start=1):
        keys[t["key"]] = {"id": i, "kind": t["kind"], "table": "tasks"}
        note = keys.get(t.get("note") or "")
        tasks.append({
            "id": i, "title": t["title"], "dueDay": t.get("dueDay"), "done": t["done"],
            "remindAt": ms(t["remindAt"]) if t.get("remindAt") else None,
            "noteId": note["id"] if note else None, "lineText": None, "createdAt": ms(t["at"]),
        })
    out_q = []
    for q in questions["questions"]:
        for k in q["expect"]:
            if k not in keys:
                raise ValueError(f"{q['id']}: unknown capture {k}")
        out_q.append({
            "id": q["id"], "question": q["q"], "kinds": [q["qtype"]] + sorted({keys[k]["kind"] for k in q["expect"]}),
            "search": q.get("search"),
            "expected_notes": [keys[k]["id"] for k in q["expect"] if keys[k]["table"] == "notes"],
            "answer": q["answer"], "key_facts": q["facts"], "evidence": [],
        })
    export = {"notes": notes, "chunks": [], "tasks": tasks}
    testset = {"about": "Synthetic capture test (scripts/capture-test).", "now": captures["now"], "questions": out_q}
    return export, testset, keys


def main(argv):
    grow = 0
    if "--grow" in argv:
        i = argv.index("--grow")
        grow = int(argv[i + 1])
        argv = argv[:i] + argv[i + 2:]
    if len(argv) != 2:
        print(__doc__)
        return 2
    out = Path(argv[1])
    out.mkdir(parents=True, exist_ok=True)
    captures = json.loads((HERE / "captures.json").read_text(encoding="utf-8"))
    questions = json.loads((HERE / "questions.json").read_text(encoding="utf-8"))
    export, testset, keys = build(captures, questions, grow)
    for name, data in (("export.json", export), ("testset.json", testset), ("keys.json", keys)):
        (out / name).write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"{len(export['notes'])} notes, {len(export['tasks'])} tasks, {len(testset['questions'])} questions -> {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
