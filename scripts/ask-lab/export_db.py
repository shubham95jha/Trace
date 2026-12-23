#!/usr/bin/env python3
"""Export a COPY of Trace dev's database for the PC Ask bench (decisions 490-499).

Reads trace.db and vectors.db from a folder (a copy of a `trace-dev-db-backup-*` folder, never the
phone's live files) and writes one JSON file that `tools/summary-bench` mode `asktest` reads:

  {"notes": [{"id", "text", "createdAt", "type", "summary", "imageText", "transcriptPending", "language", "title"}],
   "chunks": [{"noteId", "ordinal", "start", "end", "model", "vector": base64 float32 little-endian}],
   "tasks": [{"id", "title", "dueDay", "done", "remindAt", "noteId", "lineText", "createdAt"}]}

"title" (DB v14) and "tasks" (DB v15) are left out for older copies that don't have them (decision 713).

The output holds the user's notes: write it under local-audio/ (gitignored), never into git.
The database is opened read-only (`mode=ro`), so the copy is not changed either.
Standard library only.

    python scripts/ask-lab/export_db.py <db-copy-folder> <out.json>
"""
import base64
import json
import sqlite3
import sys
from contextlib import closing
from pathlib import Path

NOTE_COLUMNS = ("id", "text", "createdAt", "type", "summary", "imageText", "transcriptPending", "language", "title")
TASK_COLUMNS = ("id", "title", "dueDay", "done", "remindAt", "noteId", "lineText", "createdAt")


def connect_ro(path: Path) -> sqlite3.Connection:
    # mode=ro still reads the -wal file next to it, so recent writes are seen.
    return sqlite3.connect(f"file:{path.as_posix()}?mode=ro", uri=True)


def read_notes(db: sqlite3.Connection) -> list:
    have = {row[1] for row in db.execute("pragma table_info(notes)")}
    cols = [c for c in NOTE_COLUMNS if c in have]
    notes = []
    for row in db.execute(f"select {', '.join(cols)} from notes order by createdAt"):
        note = dict(zip(cols, row))
        for c in NOTE_COLUMNS:
            note.setdefault(c, None)
        note["transcriptPending"] = bool(note["transcriptPending"])
        notes.append(note)
    return notes


def read_tasks(db: sqlite3.Connection) -> list:
    """The Tasks table (DB v15), or [] for an older copy. Ask answers "tasks for today" from it (decision 670)."""
    have = {row[1] for row in db.execute("pragma table_info(tasks)")}
    if not have:
        return []
    cols = [c for c in TASK_COLUMNS if c in have]
    tasks = []
    for row in db.execute(f"select {', '.join(cols)} from tasks order by createdAt, id"):
        task = dict(zip(cols, row))
        task["done"] = bool(task.get("done"))
        tasks.append(task)
    return tasks


def read_chunks(db: sqlite3.Connection) -> list:
    chunks = []
    for note_id, ordinal, start, end, model, blob in db.execute(
        "select noteId, ordinal, startChar, endChar, model, embedding from chunks order by noteId, ordinal"
    ):
        if len(blob) % 4:
            raise ValueError(f"note {note_id} chunk {ordinal}: {len(blob)} bytes is not a float32 vector")
        chunks.append({
            "noteId": note_id, "ordinal": ordinal, "start": start, "end": end, "model": model,
            "vector": base64.b64encode(blob).decode("ascii"),
        })
    return chunks


def export(folder: Path) -> dict:
    # closing(): a sqlite3 connection used as "with" only commits; on Windows the file would stay locked.
    with closing(connect_ro(folder / "trace.db")) as db:
        notes = read_notes(db)
        tasks = read_tasks(db)
    chunks = []
    vectors = folder / "vectors.db"
    if vectors.exists():
        with closing(connect_ro(vectors)) as db:
            chunks = read_chunks(db)
    return {"notes": notes, "chunks": chunks, "tasks": tasks}


def main(argv: list) -> int:
    if len(argv) != 3:
        print(__doc__)
        return 2
    data = export(Path(argv[1]))
    Path(argv[2]).write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    indexed = len({c["noteId"] for c in data["chunks"]})
    # Counts only: the notes themselves are private.
    print(f"{len(data['notes'])} notes, {len(data['chunks'])} chunks ({indexed} notes indexed), {len(data['tasks'])} tasks")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
