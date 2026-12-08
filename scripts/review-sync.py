#!/usr/bin/env python3
"""Review inbox sync: the PC adds, reads back and clears tagged notes in Trace dev over USB.

Talks only to Trace dev (app.trace.android.debug), through the debug-only
ReviewSyncReceiver (app/src/debug). Never to the real Trace app.

    python scripts/review-sync.py push <folder> [--tag review] [--dry-run]
        One note per .txt file (UTF-8). Each text needs #review, #task, #result or
        #correct; --tag puts that tag in front of files that have none.
        A note that's already there with the same text isn't added twice.
    python scripts/review-sync.py pull <out.json>
        Writes every inbox note: "answered" (edited by you since it was added)
        and "unanswered".
    python scripts/review-sync.py clear <id> [<id> ...]
        Deletes those notes. The phone refuses any note without a tag.

Standard library only. No taps or screen input, so no call-state check needed.
Commit this script, never the notes' content.
"""
import argparse
import base64
import datetime
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

PACKAGE = "app.trace.android.debug"  # Trace dev. The real app is app.trace.android: never.
RECEIVER = "app.trace.android.review.ReviewSyncReceiver"
ACTION = "app.trace.android.review."
# Same rule as ReviewNotes.kt: the tag as a whole word ("#reviewed" doesn't count).
TAG_RE = re.compile(r"(?<![\w#])#(review|task|result|correct)(?!\w)", re.IGNORECASE)
TAGS = ("review", "task", "result", "correct")
MAX_LINES = 8
MAX_CHARS = 4000


class SyncError(Exception):
    pass


def adb_env():
    """PATH plus the Android SDK's platform-tools; MSYS_NO_PATHCONV for Git Bash."""
    env = os.environ.copy()
    env["MSYS_NO_PATHCONV"] = "1"
    dirs = [os.path.join(root, "platform-tools") for root in (env.get("ANDROID_HOME"), env.get("ANDROID_SDK_ROOT")) if root]
    if env.get("LOCALAPPDATA"):
        dirs.append(os.path.join(env["LOCALAPPDATA"], "Android", "Sdk", "platform-tools"))
    env["PATH"] = os.pathsep.join([env.get("PATH", "")] + dirs)
    return env


def broadcast(package, action, extras=()):
    """Sends one broadcast to Trace dev's receiver and returns its decoded JSON answer."""
    if package != PACKAGE:
        raise SyncError(f"refusing package {package!r}: this script only talks to {PACKAGE}")
    env = adb_env()
    adb = shutil.which("adb", path=env["PATH"])
    if not adb:
        raise SyncError("adb not found (looked on PATH and in the Android SDK's platform-tools)")
    cmd = [adb, "shell", "am", "broadcast", "--include-stopped-packages",
           "-n", f"{package}/{RECEIVER}", "-a", ACTION + action, *extras]
    done = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env, timeout=90)
    match = re.search(r'data="([A-Za-z0-9+/=]*)"', done.stdout)
    if not match:
        raise SyncError("no answer from Trace dev. Is the phone connected, with a Trace dev build that has the "
                        "review hook? (adb said: " + (done.stdout + done.stderr).strip()[-300:] + ")")
    reply = json.loads(base64.b64decode(match.group(1)).decode("utf-8"))
    if not reply.get("ok"):
        raise SyncError(reply.get("error", "refused"))
    return reply


def b64(text):
    return base64.b64encode(text.encode("utf-8")).decode("ascii")


def push(args):
    files = sorted(Path(args.folder).glob("*.txt"))
    if not files:
        print(f"No .txt files in {args.folder}")
        return 1
    failed = 0
    for path in files:
        text = path.read_text(encoding="utf-8-sig").strip()  # utf-8-sig: drops a BOM that Notepad adds
        problem = None
        if not text:
            problem = "empty"
        elif not TAG_RE.search(text) and not args.tag:
            problem = "no tag (#review, #task, #result or #correct); add one or pass --tag"
        elif len(text) > MAX_CHARS:
            problem = f"too long ({len(text)} characters, max {MAX_CHARS})"
        if problem:
            print(f"SKIPPED {path.name}: {problem}")
            failed += 1
            continue
        lines = text.count("\n") + 1
        if lines > MAX_LINES:
            print(f"warning: {path.name} has {lines} lines (aim for {MAX_LINES} or fewer)")
        if args.dry_run:
            print(f"would add {path.name} ({lines} lines)")
            continue
        needs_tag = args.tag and not TAG_RE.search(text)  # a file with its own tag keeps it alone
        extras = ["--es", "text64", b64(text)] + (["--es", "tag", args.tag] if needs_tag else [])
        try:
            reply = broadcast(args.package, "ADD", extras)
            print(f"{path.name} -> note {reply['id']}" + ("" if reply.get("added") else " (already there)"))
        except SyncError as e:
            print(f"FAILED {path.name}: {e}")
            failed += 1
    return 1 if failed else 0


def when(millis):
    if millis is None:
        return None
    return datetime.datetime.fromtimestamp(millis / 1000).isoformat(timespec="seconds")


def pull(args):
    notes = broadcast(args.package, "LIST")["notes"]
    for note in notes:
        note["created"] = when(note["createdAt"])
        note["edited"] = when(note.get("editedAt"))
        note["ticked"], note["unticked"] = checklist(note["text"])
    answered = [n for n in notes if n.get("editedAt") is not None]
    unanswered = [n for n in notes if n.get("editedAt") is None]
    out = {"pulledAt": datetime.datetime.now().isoformat(timespec="seconds"),
           "answered": answered, "unanswered": unanswered}
    Path(args.out).write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"{len(answered)} answered {[n['id'] for n in answered]}, "
          f"{len(unanswered)} unanswered {[n['id'] for n in unanswered]} -> {args.out}")
    # Checklists: how many boxes each note has ticked, so finished tasks can move to Done.
    for note in notes:
        if note["ticked"] or note["unticked"]:
            print(f"  note {note['id']}: {len(note['ticked'])} ticked, {len(note['unticked'])} unticked")
    return 0


# A checkbox line, as in Checklist.kt: optional spaces and "- ", then "[ ]" or "[x]", then a space or the end.
BOX_RE = re.compile(r"^[ \t]*(?:[-*][ \t]+)?\[([ xX])\](?:[ \t]|$)(.*)$")


def checklist(text):
    """The note's checkbox items: (ticked, unticked), each a list of the items' words."""
    ticked, unticked = [], []
    for line in text.split("\n"):
        match = BOX_RE.match(line)
        if match:
            (unticked if match.group(1) == " " else ticked).append(match.group(2).strip())
    return ticked, unticked


def clear(args):
    failed = 0
    for note_id in args.ids:
        try:
            broadcast(args.package, "DELETE", ["--el", "id", str(note_id)])
            print(f"deleted {note_id}")
        except SyncError as e:
            print(f"NOT deleted {note_id}: {e}")
            failed += 1
    return 1 if failed else 0


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")  # Windows consoles can't print every Hindi letter
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--package", default=PACKAGE, help=f"must be {PACKAGE}; anything else is refused")
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("push", help="add one note per .txt file in a folder")
    p.add_argument("folder")
    p.add_argument("--tag", choices=TAGS, help="tag for files that have none")
    p.add_argument("--dry-run", action="store_true", help="check the files, send nothing")
    p.set_defaults(run=push)
    p = sub.add_parser("pull", help="write the inbox notes, answered and unanswered, to a JSON file")
    p.add_argument("out")
    p.set_defaults(run=pull)
    p = sub.add_parser("clear", help="delete processed notes by id")
    p.add_argument("ids", nargs="+", type=int)
    p.set_defaults(run=clear)
    args = parser.parse_args()
    if args.package != PACKAGE:
        print(f"Refusing package {args.package!r}: this script only talks to {PACKAGE} (Trace dev).")
        return 2
    try:
        return args.run(args)
    except SyncError as e:
        print(f"Error: {e}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
