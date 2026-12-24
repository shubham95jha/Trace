#!/usr/bin/env python3
"""The one way to put a new build on Trace dev (decision 828). Your own notes are in there, so it goes step by step and
stops at the first thing that isn't right:

    python scripts/install-dev.py [<apk>] [--again] [--check]

 1. The build is Trace dev's (app.trace.android.debug, never the real Trace) and not older than what's installed.
 2. No call, no recording or transcription running, and at most one install a day (--again allows another).
 3. Your answers, ratings and the error log are copied to the PC (scripts/review-sync.py pull).
 4. The notes databases are copied to local-audio/trace-dev-db-backup-<time>/ and the copy is checked: it opens, it is
    whole, and its notes are counted.
 5. `adb install -r`: an upgrade. Never -d (older over newer), never an uninstall.
 6. Trace dev is opened, watched for 10 seconds, and its notes counted again. A crash or a missing note is said loudly.

--check does steps 1-4 and installs nothing. Standard library only.
"""
import argparse
import datetime
import importlib.util
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import devfiles  # noqa: E402  (scripts/devfiles.py)

PACKAGE = "app.trace.android.debug"
REPO = Path(__file__).resolve().parent.parent
APK = REPO / "app/build/outputs/apk/daily/app-daily.apk"  # the fast build (decision 829)
DATABASES = ("trace.db", "inbox.db", "vectors.db")
SDK = Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk"


def stop(text):
    sys.exit("STOPPED, nothing installed: " + text)


def adb(*args, timeout=90):
    done = devfiles.run(*args, timeout=timeout)
    return (done.stdout + done.stderr).decode("utf-8", errors="replace")


# ---- pure rules, tested in scripts/test_install_dev.py ----

def badging(text):
    """(package, build number) from `aapt2 dump badging`."""
    m = re.search(r"package: name='([^']+)' versionCode='(\d+)'", text)
    return (m.group(1), int(m.group(2))) if m else (None, 0)


def installed(text):
    """(build number, day of the last update) from `dumpsys package`; (None, None) when it isn't installed."""
    code = re.search(r"versionCode=(\d+)", text)
    day = re.search(r"lastUpdateTime=(\d{4}-\d\d-\d\d)", text)
    return (int(code.group(1)) if code else None, day.group(1) if day else None)


def refusal(apk_package, apk_code, phone_code, phone_day, today, again):
    """Why this build must not go on the phone now, or None."""
    if apk_package != PACKAGE:
        return f"this build is {apk_package}, not Trace dev ({PACKAGE})"
    if phone_code is None:
        return "Trace dev isn't on this phone. Is it the right phone?"
    if apk_code < phone_code:
        return f"this build ({apk_code}) is older than the one installed ({phone_code}): merge main into its branch first"
    if phone_day == today and not again:
        return "Trace dev was already updated today; --again allows another"
    return None


def busy(calls, services):
    """What an install would cut off, or None."""
    states = re.findall(r"mCallState=(\d)", calls)
    if not states or any(s != "0" for s in states):
        return "a call is on, or its state is unknown"
    if re.search(r"isForeground=true", services):
        return "Trace dev is recording, transcribing or summarising"
    return None


def count(folder):
    """Checks the copied trace.db in [folder] and counts its rows. Works on a second copy: opening one changes it."""
    with tempfile.TemporaryDirectory() as tmp:
        for f in Path(folder).glob("trace.db*"):
            shutil.copy(f, tmp)
        con = sqlite3.connect(Path(tmp) / "trace.db")
        try:
            result = con.execute("PRAGMA integrity_check").fetchone()[0]
            if result != "ok":
                raise sqlite3.DatabaseError(result)
            return {t: con.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0]
                    for t in ("notes", "conversation_segments", "correction_events", "tasks")}
        finally:
            con.close()


def losses(before, after):
    return [f"{t}: {before[t]} before, {after[t]} now" for t in before if after[t] < before[t]]


# ---- the phone ----

def copy_databases(folder):
    """Copies every database with its helper files. Tried again if Trace wrote in the middle of the copy."""
    folder.mkdir(parents=True)
    problem = None
    for _ in range(3):
        names = [name + suffix for name in DATABASES for suffix in ("", "-wal", "-shm")]
        with ThreadPoolExecutor(len(names)) as pool:  # all at once: quicker, and a database and its -wal belong together
            copies = list(pool.map(lambda n: devfiles.read(f"databases/{n}"), names))
        for name, data in zip(names, copies):
            if data is not None:
                (folder / name).write_bytes(data)
            else:
                (folder / name).unlink(missing_ok=True)
        if (folder / "trace.db").exists():
            try:
                return count(folder)
            except sqlite3.Error as e:
                problem = e
        time.sleep(2)
    raise RuntimeError(f"couldn't get a good copy of the notes ({problem or 'trace.db not readable'})")


def private_folder():
    for parent in (REPO, *REPO.parents):
        if (parent / "local-audio").exists():
            return parent / "local-audio"
    stop("no local-audio folder to back up into")


def review_sync():
    spec = importlib.util.spec_from_file_location("review_sync", REPO / "scripts/review-sync.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("apk", nargs="?", default=str(APK))
    parser.add_argument("--again", action="store_true", help="a second install on the same day")
    parser.add_argument("--check", action="store_true", help="steps 1-4 only: installs nothing")
    args = parser.parse_args()
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")

    apk = Path(args.apk)
    if not apk.exists():
        stop(f"no build at {apk}")
    tools = sorted((SDK / "build-tools").glob("*/aapt2.exe"))
    if not tools:
        stop("aapt2 not found in the Android SDK")
    about = subprocess.run([str(tools[-1]), "dump", "badging", str(apk)], capture_output=True).stdout.decode("utf-8", errors="replace")
    package, code = badging(about)
    phone_code, phone_day = installed(adb("shell", f"dumpsys package {PACKAGE}"))
    why = refusal(package, code, phone_code, phone_day, datetime.date.today().isoformat(), args.again or args.check)
    why = why or busy(adb("shell", "dumpsys telephony.registry"), adb("shell", f"dumpsys activity services {PACKAGE}"))
    if why:
        stop(why)
    print(f"1-2. build {code} over {phone_code}: fine, and Trace dev is idle")

    stamp = datetime.datetime.now().strftime("%Y-%m-%d-%H%M")
    folder = private_folder() / f"trace-dev-db-backup-{stamp}"
    if folder.exists():
        stop(f"{folder.name} exists already: try again in a minute")
    try:
        before = copy_databases(folder)
        sync = review_sync()
        if sync.pull(argparse.Namespace(package=PACKAGE, out=str(folder / "review-inbox.json"))) != 0:
            stop("your answers couldn't be copied")
    except (RuntimeError, devfiles.PhoneError, subprocess.TimeoutExpired) as e:
        stop(str(e))
    except Exception as e:  # review-sync's own error type
        stop(f"your answers couldn't be copied ({e})")
    print(f"3-4. copied and checked: {before} -> {folder}")
    if args.check:
        print("--check: nothing installed")
        return 0

    # Asked again: copying took a moment, and a recording may have started.
    why = busy(adb("shell", "dumpsys telephony.registry"), adb("shell", f"dumpsys activity services {PACKAGE}"))
    if why:
        stop(why)
    out = adb("install", "-r", str(apk), timeout=300)
    if "Success" not in out:
        stop("Android refused it: " + out.strip()[-300:])
    # The fast build only (decision 829): prepare its most-used code now, not some night while charging. A debug build
    # says no to this, which is fine. Its crash reports use shortened names: mapping.txt turns them back.
    print("5. installed;", "its most-used code is prepared" if devfiles.prepare_code(PACKAGE) else "code not prepared (normal for a debug build)")
    mapping = apk.parents[2] / "mapping" / apk.parent.name / "mapping.txt"
    if mapping.exists():
        shutil.copy(mapping, folder / "mapping-of-the-build-installed-next.txt")

    since = adb("shell", "date '+%m-%d %H:%M:%S.000'").strip()
    adb("shell", f"am start -n {PACKAGE}/app.trace.android.MainActivity")
    time.sleep(10)
    crash = adb("shell", f"logcat -b crash -d -T '{since}'")
    problems = []
    if PACKAGE in crash:
        problems.append("it CRASHED: " + " | ".join(crash.strip().splitlines()[:6]))
    if not adb("shell", f"pidof {PACKAGE}").strip():
        problems.append("it isn't running any more")
    after_folder = Path(tempfile.mkdtemp()) / "after"
    try:
        after = copy_databases(after_folder)
        problems += losses(before, after)
        print(f"6. opened; now {after}")
    except (RuntimeError, devfiles.PhoneError) as e:
        problems.append(str(e))
    finally:
        shutil.rmtree(after_folder.parent, ignore_errors=True)
    if problems:
        print("PROBLEM after installing. The backup is in " + str(folder))
        print("\n".join("- " + p for p in problems))
        return 1
    print("All fine.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
