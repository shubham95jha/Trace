#!/usr/bin/env python3
"""Turn the lines you corrected in Trace dev into files for tools/transcript-score (decision 170).

You correct the car conversation line by line in the app ("Correct", decision 162). This script reads
a copy of Trace dev's database on the PC and writes, for one conversation and one stretch of time:

  reference.md          what you accept as right: your correction where you made one, otherwise the
                        line as the app shows it (a line you left alone counts as right, so only use a
                        stretch you have gone through)
  trace-model.md        what the model wrote (Devanagari, untouched)
  trace-with-fixes.md   what the model wrote plus your fix list's automatic changes (not your own edits)

Then score them, e.g. (Git Bash, repo root, Windows-style paths):
  ./gradlew --offline -q -p tools/transcript-score run --args="$D/reference.md $D/scores.md \
      Trace=$D/trace-model.md Trace+fixes=$D/trace-with-fixes.md Google=...@00:00-04:36"

Steps:
  1. Copy the database off the phone (read-only on the phone; needs the phone plugged in and USB debugging):
       python scripts/corrections-export.py pull
     It copies databases/trace.db (and the -wal/-shm files) with scripts/devfiles.py
     into local-audio/trace-dev-db/. Nothing on the phone is changed. Never clear or uninstall Trace dev:
     it holds your corrections.
  2. See which conversation is which:
       python scripts/corrections-export.py list
  3. Export one:
       python scripts/corrections-export.py export --note 42 --from 00:00 --to 04:36

Everything it writes contains family speech: it stays in local-audio/ (gitignored).
Standard library only.
"""
import argparse
import datetime
import shutil
import sqlite3
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import devfiles  # noqa: E402  (scripts/devfiles.py)

REPO = Path(__file__).resolve().parent.parent
LOCAL = REPO / "local-audio"
if not LOCAL.exists():  # a worktree: the private folder lives in the main checkout
    for parent in REPO.parents:
        if (parent / "local-audio").exists():
            LOCAL = parent / "local-audio"
            break
DEFAULT_DB_DIR = LOCAL / "trace-dev-db"
PACKAGE = "app.trace.android.debug"  # Trace dev only, never the real Trace
BY_YOU, BY_FIX_LIST = 1, 2


def pull(args):
    out = Path(args.dir)
    out.mkdir(parents=True, exist_ok=True)
    for name in ("trace.db", "trace.db-wal", "trace.db-shm"):
        target = out / name
        try:
            data = devfiles.read(f"databases/{name}")
        except devfiles.PhoneError as e:
            sys.exit(f"Couldn't read {name} from {PACKAGE}: {e}")
        if data is None:
            if name == "trace.db":
                sys.exit(f"There is no {name} in {PACKAGE}")
            target.unlink(missing_ok=True)  # no WAL file on the phone: an old copy here would be wrong
            continue
        target.write_bytes(data)
        print(f"{name}: {len(data):,} bytes")
    print(f"-> {out}")
    return 0


def connect(db_dir):
    db = Path(db_dir) / "trace.db"
    if not db.exists():
        sys.exit(f"No {db}. Run `python scripts/corrections-export.py pull` first (phone plugged in).")
    # A working copy: opening a database with a WAL file writes to it, and the pulled copy should stay as pulled.
    work = Path(db_dir) / "work"
    work.mkdir(exist_ok=True)
    for name in ("trace.db", "trace.db-wal", "trace.db-shm"):
        (work / name).unlink(missing_ok=True)
        if (Path(db_dir) / name).exists():
            shutil.copyfile(Path(db_dir) / name, work / name)
    con = sqlite3.connect(work / "trace.db")
    con.row_factory = sqlite3.Row
    columns = {r["name"] for r in con.execute("PRAGMA table_info(conversation_segments)")}
    if "correctedText" not in columns:
        sys.exit("This database is from before version 8: it has no corrections yet.")
    return con


def clock(ms):
    s = max(0, ms) // 1000
    h, m, s = s // 3600, s % 3600 // 60, s % 60
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m:02d}:{s:02d}"


def parse_clock(text):
    parts = [int(p) for p in text.split(":")]
    seconds = 0
    for p in parts:
        seconds = seconds * 60 + p
    return seconds * 1000


def label(speaker):
    # The same names the app shows (SpeakerLabels): 0 is you, -1 unknown.
    return "Me" if speaker == 0 else "Someone" if speaker < 0 else f"Speaker {speaker}"


def one_line(text):
    return " ".join(text.split())


def list_notes(args):
    con = connect(args.dir)
    rows = con.execute("""
        SELECT n.id, n.createdAt, n.audioDurationMs, n.language,
               COUNT(s.id) AS lines,
               SUM(CASE WHEN s.correctedBy = ? THEN 1 ELSE 0 END) AS yours,
               SUM(CASE WHEN s.correctedBy = ? THEN 1 ELSE 0 END) AS fixed
        FROM notes n LEFT JOIN conversation_segments s ON s.noteId = n.id
        WHERE n.type = 'CONVERSATION'
        GROUP BY n.id ORDER BY n.createdAt DESC""", (BY_YOU, BY_FIX_LIST)).fetchall()
    print(f"{'id':>5}  {'recorded':<16}  {'length':>8}  {'lines':>5}  {'yours':>5}  {'fixed':>5}")
    for r in rows:
        when = datetime.datetime.fromtimestamp(r["createdAt"] / 1000).strftime("%Y-%m-%d %H:%M")
        print(f"{r['id']:>5}  {when:<16}  {clock(r['audioDurationMs'] or 0):>8}  {r['lines']:>5}  "
              f"{r['yours'] or 0:>5}  {r['fixed'] or 0:>5}")
    return 0


def said_right(con, note, segments):
    """The lines you said are right ("This line is right", decision 910): not corrected by you, and the newest entry for
    their stretch of the recording has the same text before and after."""
    events = con.execute("SELECT * FROM correction_events WHERE noteId = ? ORDER BY createdAt, id", (note,)).fetchall()
    out = []
    for s in segments:
        if s["correctedBy"] == BY_YOU:
            continue
        same = [e for e in events if min(s["endMs"], e["endMs"]) - max(s["startMs"], e["startMs"])
                >= 0.8 * max(s["endMs"] - s["startMs"], e["endMs"] - e["startMs"], 1)]
        if same and same[-1]["beforeText"] == same[-1]["afterText"]:
            out.append(s)
    return out


def export(args):
    con = connect(args.dir)
    start, end = parse_clock(args.start), parse_clock(args.end)
    segments = con.execute(
        "SELECT * FROM conversation_segments WHERE noteId = ? AND startMs >= ? AND startMs < ? ORDER BY startMs",
        (args.note, start, end)).fetchall()
    if not segments:
        sys.exit(f"Conversation {args.note} has no lines between {args.start} and {args.end}.")
    out = Path(args.out) if args.out else LOCAL / f"corrections-note{args.note}"
    out.mkdir(parents=True, exist_ok=True)

    has_speaker = "correctedSpeaker" in segments[0].keys()  # database version 9 ("Who said this?", decision 174)

    def your_speaker(s):
        return s["correctedSpeaker"] if has_speaker and s["correctedSpeaker"] is not None else s["speaker"]

    def write(name, text_of, speaker_of=lambda s: s["speaker"]):
        lines = [f"[{clock(s['startMs'])}] {label(speaker_of(s))}: {one_line(text_of(s))}" for s in segments]
        (out / name).write_text("\n".join(lines) + "\n", encoding="utf-8")

    # The reference has your speakers, so the scorer's speaker table measures the model's labels against yours.
    write("reference.md", lambda s: s["correctedText"] or s["text"], your_speaker)
    write("trace-model.md", lambda s: s["text"])
    write("trace-with-fixes.md", lambda s: s["correctedText"] if s["correctedBy"] == BY_FIX_LIST else s["text"])

    yours = [s for s in segments if s["correctedBy"] == BY_YOU]
    fixed = sum(1 for s in segments if s["correctedBy"] == BY_FIX_LIST)
    last = con.execute("SELECT MAX(createdAt) FROM correction_events WHERE noteId = ? AND beforeText <> afterText", (args.note,)).fetchone()[0]
    right = said_right(con, args.note, segments)
    speakers = sum(1 for s in segments if has_speaker and s["correctedSpeaker"] is not None)
    print(f"{len(segments)} lines from {args.start} to {args.end}: {len(yours)} corrected by you, {fixed} by the fix list, "
          f"{speakers} with the speaker changed, {len(right)} you said are right as they are.")
    if last:
        print(f"Last correction: {datetime.datetime.fromtimestamp(last / 1000):%Y-%m-%d %H:%M}.")
    if yours or right:
        furthest = max(s["startMs"] for s in yours + right)
        print(f"The furthest line you checked is at {clock(furthest)}. Lines after it count as right only if you checked them.")
    else:
        print("WARNING: nothing corrected in this stretch yet, so the reference is just the model's text.")
    print(f"-> {out}")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("pull", help="copy Trace dev's database off the phone (read-only)")
    p.add_argument("--dir", default=str(DEFAULT_DB_DIR))
    p.set_defaults(run=pull)
    p = sub.add_parser("list", help="list conversations with how many lines you corrected")
    p.add_argument("--dir", default=str(DEFAULT_DB_DIR))
    p.set_defaults(run=list_notes)
    p = sub.add_parser("export", help="write reference.md, trace-model.md, trace-with-fixes.md")
    p.add_argument("--dir", default=str(DEFAULT_DB_DIR))
    p.add_argument("--note", type=int, required=True)
    p.add_argument("--from", dest="start", default="00:00")
    p.add_argument("--to", dest="end", default="04:36")
    p.add_argument("--out", help="folder to write to (default local-audio/corrections-note<id>)")
    p.set_defaults(run=export)
    args = parser.parse_args()
    return args.run(args)


if __name__ == "__main__":
    sys.exit(main())
