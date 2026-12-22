#!/usr/bin/env python3
"""Input for the memory-cards bench (roadmap step 2.1, decisions 590-599).

Reads a COPY of Trace dev's trace.db (never the phone's live files; opened read-only) and writes the text the
`cards` bench mode turns into memory cards:

  {"sources": [{"noteId", "type": "TEXT" | "CONVERSATION", "createdAt", "lines": [{"n", "text"}]}]}

- Every typed (TEXT) note that isn't empty: its own text, one entry per non-blank line, numbered from 1 as the
  note's lines are (blank lines keep their number). Text read from an attached picture is left out: it's OCR,
  not something the user typed.
- Each conversation given with --conversations (default 126): ONLY the lines the user corrected by hand
  (correctedBy = 1, BY_YOU). Lines changed only by the fix list (correctedBy = 2) are left out: one word was
  swapped by a rule and the rest of the line is still the recognizer's. A line's number is its place in the
  whole recording (1 = first line), and it starts with who spoke: the person's name if the user named the
  speaker, else "Me" / "Speaker N" (the user's "Who said this?" choice wins over the model's label).

The output holds the user's notes: write it under local-audio/ (gitignored), never into git. Standard library.

    python scripts/ask-lab/cards_input.py <db-copy-folder> <out.json> [--conversations 126,12]
"""
import json
import sqlite3
import sys
from contextlib import closing
from pathlib import Path

BY_YOU = 1


def connect_ro(path: Path) -> sqlite3.Connection:
    return sqlite3.connect(f"file:{path.as_posix()}?mode=ro", uri=True)


def typed_notes(db: sqlite3.Connection) -> list:
    out = []
    for note_id, text, created in db.execute(
        "select id, text, createdAt from notes where type = 'TEXT' and transcriptPending = 0 order by createdAt"
    ):
        lines = [{"n": i + 1, "text": line.strip()} for i, line in enumerate((text or "").split("\n")) if line.strip()]
        if lines:
            out.append({"noteId": note_id, "type": "TEXT", "createdAt": created, "lines": lines})
    return out


def speaker_name(speaker: int, names: dict) -> str:
    if speaker in names:
        return names[speaker]
    if speaker == 0:
        return "Me"
    return "Someone" if speaker < 0 else f"Speaker {speaker}"


def corrected_lines(db: sqlite3.Connection, note_id: int) -> dict | None:
    row = db.execute("select createdAt from notes where id = ? and type = 'CONVERSATION'", (note_id,)).fetchone()
    if row is None:
        return None
    names = {
        speaker: name
        for speaker, name in db.execute(
            "select s.speaker, p.name from conversation_speakers s join people p on p.id = s.personId where s.noteId = ?",
            (note_id,),
        )
    }
    segments = db.execute(
        "select speaker, correctedSpeaker, correctedBy, correctedText from conversation_segments "
        "where noteId = ? order by startMs, id",
        (note_id,),
    ).fetchall()
    lines = []
    for position, (speaker, chosen, by, corrected) in enumerate(segments, start=1):
        if by != BY_YOU or not (corrected or "").strip():
            continue
        who = speaker_name(chosen if chosen is not None else speaker, names)
        lines.append({"n": position, "text": f"{who}: {corrected.strip()}"})
    return {"noteId": note_id, "type": "CONVERSATION", "createdAt": row[0], "lines": lines,
            "totalLines": len(segments)}


def main(argv: list) -> int:
    args = [a for a in argv[1:] if not a.startswith("--")]
    conversations = [126]
    if "--conversations" in argv:
        conversations = [int(x) for x in argv[argv.index("--conversations") + 1].split(",") if x.strip()]
        args = [a for a in args if a != argv[argv.index("--conversations") + 1]]
    if len(args) != 2:
        print(__doc__)
        return 2
    folder, out = Path(args[0]), Path(args[1])
    with closing(connect_ro(folder / "trace.db")) as db:
        sources = typed_notes(db)
        for note_id in conversations:
            conv = corrected_lines(db, note_id)
            if conv is None:
                print(f"conversation {note_id}: not found")
            elif not conv["lines"]:
                print(f"conversation {note_id}: no lines corrected by hand; skipped")
            else:
                print(f"conversation {note_id}: {len(conv['lines'])} of {conv['totalLines']} lines corrected by hand")
                sources.append(conv)
    out.write_text(json.dumps({"sources": sources}, ensure_ascii=False), encoding="utf-8")
    # Counts only: the notes themselves are private.
    print(f"{len(sources)} sources, {sum(len(s['lines']) for s in sources)} lines")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
