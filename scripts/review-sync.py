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
        and "unanswered". Also copies Trace dev's error log (crashes, failures,
        times Android closed it; no note text) into local-audio/error-logs/<date>/, and your answer
        ratings (👍 / 👎, with questions and answers: private) into local-audio/feedback/<date>/.
    python scripts/review-sync.py errors
        Copies only the error log, as above.
    python scripts/review-sync.py feedback
        Copies only the answer ratings, as above. Then scripts/ask-lab/feedback_to_testset.py turns each 👎 with
        a right answer into a new Ask bench question.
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
# Trace dev's error log (app/src/main/kotlin/app/trace/android/errors/LogFiles.kt): in the app's private
# "no backup" folder. `run-as` (debug builds only) starts in the app's data folder, so these paths are relative.
ERROR_LOG_FILES = ("no_backup/error-log/errors.1.jsonl", "no_backup/error-log/errors.jsonl")
# Answer ratings (app/src/main/kotlin/app/trace/android/feedback/AnswerFeedback.kt, decision 581): private, since
# they hold questions and answers. Same folder rules as the error log.
FEEDBACK_FILE = "no_backup/feedback/feedback.jsonl"
REPO = Path(__file__).resolve().parent.parent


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
    # The error log comes along at every pull; a problem with it never fails the inbox pull.
    try:
        pull_error_log(args.package)
    except SyncError as e:
        print(f"error log: not copied ({e})")
    try:
        pull_feedback(args.package)
    except SyncError as e:
        print(f"answer ratings: not copied ({e})")
    return 0


def private_folder():
    """local-audio/ (gitignored). From a worktree, the main checkout's one."""
    local = REPO / "local-audio"
    if not local.exists():
        for parent in REPO.parents:
            if (parent / "local-audio").exists():
                return parent / "local-audio"
    return local


def read_app_file(package, path):
    """One file from Trace dev's private storage, through run-as (debug builds only). None if it isn't there."""
    if package != PACKAGE:
        raise SyncError(f"refusing package {package!r}: this script only talks to {PACKAGE}")
    env = adb_env()
    adb = shutil.which("adb", path=env["PATH"])
    if not adb:
        raise SyncError("adb not found (looked on PATH and in the Android SDK's platform-tools)")
    done = subprocess.run([adb, "exec-out", "run-as", package, "cat", path], capture_output=True, env=env, timeout=90)
    out = done.stdout
    if done.returncode != 0 or out.startswith(b"cat:") or out.startswith(b"run-as:"):
        if b"No such file" in out or b"No such file" in done.stderr:
            return None
        if b"device" in done.stderr and (b"not found" in done.stderr or b"offline" in done.stderr):
            raise SyncError("no phone connected")
        return None
    return out


def error_entries(raw_lines):
    """The log's JSON lines as dicts; a line cut short by a crash is skipped."""
    entries = []
    for line in raw_lines:
        try:
            entry = json.loads(line)
        except ValueError:
            continue
        if isinstance(entry, dict) and "t" in entry and "what" in entry:
            entries.append((line, entry))
    return entries


def entry_text(e):
    """One entry as readable text, like Trace's own Share."""
    lines = [f"{when(e['t'])}  {e['what']}" + (f"  (and {e['repeats']} more times)" if e.get("repeats") else "")]
    details = [e.get("kind", "").lower(), e.get("feature", "")]
    for key, label in (("area", "code"), ("doing", "busy"), ("thread", "thread")):
        if e.get(key):
            details.append(f"{label}: {e[key]}")
    lines.append("  " + " · ".join(d for d in details if d))
    mem = e.get("mem", {})
    mem_text = ", ".join(f"{k} {v}" for k, v in mem.items())
    lines.append(f"  Trace {e.get('app')} ({e.get('build')}) · Android {e.get('android')} · {mem_text or 'memory unknown'}")
    if e.get("exit"):
        lines.append(f"  exit: {json.dumps(e['exit'], ensure_ascii=False)}")
    if e.get("error"):
        lines.append(f"  {e['error']}")
    lines += [f"    {s}" for s in e.get("stack", [])]
    return "\n".join(lines)


def pull_error_log(package):
    """Copies Trace dev's error log into local-audio/error-logs/<date>/: errors.jsonl (raw, merged with any
    earlier pull of the same day, so a second pull or a Clear in the app loses nothing) and errors.txt (readable,
    newest first). Prints what is new since the last pull."""
    raw = []
    found = False
    for path in ERROR_LOG_FILES:
        data = read_app_file(package, path)
        if data is not None:
            found = True
            raw += data.decode("utf-8", errors="replace").splitlines()
    if not found:
        print("error log: none on the phone (nothing recorded yet, or a Trace dev older than the error log)")
        return
    root = private_folder() / "error-logs"
    seen_before = set()
    if root.exists():
        for old in root.glob("*/errors.jsonl"):
            seen_before.update(old.read_text(encoding="utf-8").splitlines())
    folder = root / datetime.date.today().isoformat()
    folder.mkdir(parents=True, exist_ok=True)
    jsonl = folder / "errors.jsonl"
    earlier = jsonl.read_text(encoding="utf-8").splitlines() if jsonl.exists() else []
    merged = {}
    for line, entry in error_entries(earlier + raw):
        merged[line] = entry
    ordered = sorted(merged.items(), key=lambda item: item[1]["t"])
    jsonl.write_text("".join(line + "\n" for line, _ in ordered), encoding="utf-8")
    newest_first = [entry for _, entry in reversed(ordered)]
    (folder / "errors.txt").write_text(
        f"Trace dev error log, pulled {datetime.datetime.now().isoformat(timespec='seconds')}, newest first.\n\n"
        + "\n\n".join(entry_text(e) for e in newest_first) + "\n", encoding="utf-8")
    new = [entry for line, entry in ordered if line not in seen_before]
    print(f"error log: {len(ordered)} entries, {len(new)} new since the last pull -> {folder}")
    for e in new[-15:]:
        print(f"  {when(e['t'])}  {e['what']}" + (f" (x{e['repeats'] + 1})" if e.get("repeats") else ""))
    if len(new) > 15:
        print(f"  … and {len(new) - 15} older new ones (see errors.txt)")


def errors(args):
    pull_error_log(args.package)
    return 0


def latest_ratings(lines):
    """The newest line per answer id (a changed rating is a new line with the same id); taken back (NONE) dropped."""
    latest = {}
    for line in lines:
        try:
            entry = json.loads(line)
        except ValueError:
            continue
        if isinstance(entry, dict) and "id" in entry and "rating" in entry:
            latest.pop(entry["id"], None)
            latest[entry["id"]] = entry
    return [e for e in latest.values() if e["rating"] != "NONE"]


def pull_feedback(package):
    """Copies the answer ratings into local-audio/feedback/<date>/feedback.jsonl, merged with any earlier pull of the
    same day (so a Clear in the app loses nothing pulled before). Prints counts only: the lines hold your questions."""
    data = read_app_file(package, FEEDBACK_FILE)
    if data is None:
        print("answer ratings: none on the phone (nothing rated yet, or a Trace dev older than ratings)")
        return
    raw = [line for line in data.decode("utf-8", errors="replace").splitlines() if line.strip()]
    folder = private_folder() / "feedback" / datetime.date.today().isoformat()
    folder.mkdir(parents=True, exist_ok=True)
    jsonl = folder / "feedback.jsonl"
    earlier = jsonl.read_text(encoding="utf-8").splitlines() if jsonl.exists() else []
    merged = list(dict.fromkeys(earlier + raw))  # keeps order, drops lines already copied
    jsonl.write_text("".join(line + "\n" for line in merged), encoding="utf-8")
    rated = latest_ratings(merged)
    up = sum(1 for e in rated if e["rating"] == "UP")
    down = [e for e in rated if e["rating"] == "DOWN"]
    with_answer = sum(1 for e in down if (e.get("rightAnswer") or "").strip())
    print(f"answer ratings: {up} 👍, {len(down)} 👎 ({with_answer} with a right answer) -> {jsonl}")


def feedback(args):
    pull_feedback(args.package)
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
    p = sub.add_parser("errors", help="copy only Trace dev's error log into local-audio/error-logs/<date>/")
    p.set_defaults(run=errors)
    p = sub.add_parser("feedback", help="copy only the answer ratings into local-audio/feedback/<date>/")
    p.set_defaults(run=feedback)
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
