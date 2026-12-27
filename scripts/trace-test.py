#!/usr/bin/env python3
"""Installs, fills and measures "Trace test", the app new versions are tried in (decision 826). Made-up notes only.

    python scripts/trace-test.py install [<apk>]   install or upgrade it (default: the APK `:app:assembleTrial` made)
    python scripts/trace-test.py fill              empty it and fill it with the made-up notes; prints the long note's id
    python scripts/trace-test.py top-up            add the checks' own notes to an older fill, keeping everything
    python scripts/trace-test.py measure <label>   speed of the main screens, one JSON line in build/trace-test-speed.jsonl
    python scripts/trace-test.py compare           the measured labels side by side
    python scripts/trace-test.py check             walk through the screens and say what's wrong; writes one made-up note
    python scripts/trace-test.py models            copy the AI models in (3 GB; needs the slow build), then install the fast one
    python scripts/trace-test.py try-models        one real transcription and one real answer
    python scripts/trace-test.py restore           put the phone's settings back after a run that was cut off

The phone checks (decisions 880-885; order, times and what they cover: docs/design/holiday-phone-checks.md):
    python scripts/trace-test.py first             has to pass on this install before any of the others will run
    python scripts/trace-test.py search | back | ask | chat | record | record-long | resume | resume-end | background | fixes |
                                 images | photo | widgets | reminders | requests | evening | features  [<check> …]
Each check prints OK or FAILED and what was seen. Name one or more checks after the group to repeat only those.

It can only touch Trace test (app.trace.android.trial): the package name is fixed below, and never Trace dev or the real
Trace. Before every tap or swipe it checks that no call is on and that Trace test is the app in front; otherwise it stops.
A group also stops at its next tap once a real finger touches the screen.

`measure` takes about a minute:
- open: a cold start, the time until the first picture (Android's own "TotalTime"), median of 8;
- home, conversation: Android's frame counts while scrolling (`dumpsys gfxinfo`): how long a frame took and how many
  came late. The conversation has 345 lines, like the longest real one.
Standard library only.
"""
import argparse
import functools
import hashlib
import json
import os
import re
import sqlite3
import statistics
import subprocess
import sys
import tempfile
import time
import wave
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import devfiles  # noqa: E402  (scripts/devfiles.py)

PACKAGE = "app.trace.android.trial"
MAIN = f"{PACKAGE}/app.trace.android.MainActivity"
FILLER = f"{PACKAGE}/app.trace.android.trial.TrialNotesReceiver"
LONG = "A long evening at home"  # its title in TrialNotes.kt
devfiles.PACKAGE = PACKAGE  # so nothing here can read Trace dev either
REPO = Path(__file__).resolve().parent.parent
APK = REPO / "app/build/outputs/apk/trial/app-trial.apk"
RESULTS = REPO / "build/trace-test-speed.jsonl"
STATE = REPO / "build/trace-test-note.txt"
STARTS = 8
FIRST = REPO / "build/trace-test-first.txt"  # the install on which `first` passed
SETTINGS = REPO / "build/trace-test-settings.json"  # the phone's own settings while a check has changed them
GUARDED = re.compile(r"TRACE-(DONE|NO)")


def adb(*args, timeout=60, check=True):
    done = devfiles.run(*args, timeout=timeout)
    if done.returncode != 0 and args[:1] == ("shell",) and args[1].startswith("dumpsys"):
        time.sleep(1)  # reading the phone's state sometimes fails once; asking again changes nothing
        done = devfiles.run(*args, timeout=timeout)
    out, err = (x.decode("utf-8", errors="replace") for x in (done.stdout, done.stderr))
    if check and done.returncode != 0:
        sys.exit(f"adb {' '.join(args)[:80]} failed: {(err or out).strip()[:300]}")
    return out


def shell(command, **kw):
    return adb("shell", command, **kw)


def ready():
    """Stops unless the phone is unlocked and nobody is on a call."""
    calls = re.findall(r"mCallState=(\d)", shell("dumpsys telephony.registry"))
    if not calls or any(c != "0" for c in calls):
        sys.exit("A call is on (or its state is unknown): not touching the phone.")
    if "isKeyguardShowing=false" not in shell("dumpsys window") or "mWakefulness=Awake" not in shell("dumpsys power"):
        sys.exit("The phone is locked: unlock it first.")


def cool():
    """Stops on a warm phone: it slows itself down, and the numbers would be wrong."""
    status = re.search(r"Thermal Status: (\d)", shell("dumpsys thermalservice"))
    warm = int(re.search(r"temperature: (\d+)", shell("dumpsys battery")).group(1)) / 10
    if not status or status.group(1) not in "01" or warm > 41:  # 1 = "light": alternate the builds, so it hits both
        sys.exit(f"The phone is too warm to measure ({warm} C, thermal status {status and status.group(1)}): let it cool down.")
    return int(status.group(1))


# Runs on the phone in one go with the tap itself, so that nothing can come in between: no call on any SIM, the phone
# unlocked, the notification shade closed and Trace test the app in front.
GUARD = (
    "c=$(dumpsys telephony.registry | grep -o 'mCallState=[0-9]*' | sort -u); "
    "w=$(dumpsys window | grep -E 'isKeyguardShowing=|mCurrentFocus='); "
    "t=$(dumpsys activity activities | grep -m1 topResumedActivity=); "
    'ok=no; if [ "$c" = "mCallState=0" ]; then case "$w" in *NotificationShade*) ;; *isKeyguardShowing=false*) '
    f'case "$t" in *" {PACKAGE}/"*) ok=yes;; esac;; esac; fi; '
)


FINGER = []  # while a group runs: the process that ends at the first touch by a real finger


def watch_for_a_finger():
    """adb's own taps don't pass through the touch screen's device, so anything seen there is a hand."""
    device = None
    for line in shell("getevent -pl 2>/dev/null").splitlines():
        if found := re.match(r"add device \d+: (\S+)", line):
            device = found[1]
        if "ABS_MT_POSITION_X" in line:
            FINGER[:] = [subprocess.Popen([devfiles.adb_path(), "shell", f"getevent -qc 1 {device}"],
                                          stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)]
            return
    print("(no touch screen found to watch: a finger on it won't stop this run)")


def nobody_touches():
    if FINGER and FINGER[0].poll() is not None:
        sys.exit("Somebody touched the phone, or the cable came out: stopped.")


def act(command):
    """The only way a tap, swipe, key or letter reaches the phone."""
    nobody_touches()
    out = shell(GUARD + f'if [ $ok = yes ]; then {command}; echo TRACE-DONE; else echo TRACE-NO; fi', check=False)
    answer = GUARDED.findall(out)
    if answer != ["DONE"]:
        in_front()  # says what is in the way
        sys.exit("Not tapped: a call, the lock, the notification shade or another app was in the way. " + out.strip()[-200:])


def in_front():
    """Stops unless Trace test is the app on screen, so no tap can ever land in another app."""
    ready()
    top = re.search(r"topResumedActivity=.*", shell("dumpsys activity activities"))
    if not top or f" {PACKAGE}/" not in top.group():
        sys.exit("Trace test isn't in front any more: stopped. " + (top.group() if top else ""))


def install(args):
    apk = Path(args.apk or APK)
    if not apk.exists():
        sys.exit(f"No {apk}. Build it: ./gradlew :app:assembleTrial")
    print(adb("install", "-r", str(apk), timeout=300).strip())
    print("most-used code prepared:", devfiles.prepare_code(PACKAGE), "(never for the slow build)")
    print(re.search(r"versionCode=\d+", shell(f"dumpsys package {PACKAGE}")).group())


def fill(_):
    print("clear:", shell(f"pm clear {PACKAGE}").strip())
    # Without this the first start would show Android's "send you notifications?" box in the middle of a measurement.
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS", check=False)
    out = shell(f"am broadcast --include-stopped-packages -n {FILLER}", timeout=120)
    done = re.search(r'data="ok (\d+)"', out)
    if not done:
        sys.exit("Not filled: " + out.strip()[-300:])
    STATE.parent.mkdir(exist_ok=True)
    STATE.write_text(done.group(1))
    # Clearing the app also threw away what install() prepared.
    print("filled; the long conversation is note", done.group(1), "- most-used code prepared:", devfiles.prepare_code(PACKAGE))


def top_up(_):
    """What the phone checks need and an older `fill` didn't make. Unlike `fill` it keeps the notes, models and clips."""
    print(helper("top-up", timeout=120))


def private_copy(source, target):
    """Copies a file from the PC into Trace test's private folder and compares the checksums. The slow build only."""
    want = hashlib.sha256()
    with open(source, "rb") as f:
        while block := f.read(1 << 22):
            want.update(block)
    check_sum = lambda: shell(f"run-as {PACKAGE} sha256sum {target} 2>/dev/null", timeout=300, check=False)[:64]
    if check_sum() == want.hexdigest():
        return "there already"
    shell(f"run-as {PACKAGE} mkdir -p {target.rsplit('/', 1)[0]}")
    with open(source, "rb") as f:
        subprocess.run([devfiles.adb_path(), "exec-in", f"run-as {PACKAGE} sh -c 'umask 077; cat > {target}'"], stdin=f, timeout=900,
                       env=dict(os.environ, MSYS_NO_PATHCONV="1"))
    for _ in range(10):  # adb returns before the phone has written the last bytes
        if check_sum() == want.hexdigest():
            return "copied"
        time.sleep(1)
    sys.exit(f"{target} arrived damaged")


def models(args):
    """The AI models, from the main checkout's local-models/ and speech-test/models/. About 3 GB."""
    if "DEBUGGABLE" not in shell(f"dumpsys package {PACKAGE}"):
        sys.exit("Install the slow build first (-Ptrial.slow): only it lets the PC write into its folder.")
    main_folder = next(p for p in REPO.parents if (p / "local-models").exists())
    speech, ai = main_folder / "speech-test/models", main_folder / "local-models"
    files = {
        "indicconformer-hi/model.int8.onnx": speech / "indicconformer-hi/model.int8.onnx",
        "indicconformer-hi/tokens.txt": speech / "indicconformer-hi/tokens.txt",
        # Voice notes and "English meeting" (decisions 865, 107).
        "hinglish-swift/encoder.int8.onnx": speech / "hinglish-swift/encoder.int8.onnx",
        "hinglish-swift/decoder.int8.onnx": speech / "hinglish-swift/decoder.int8.onnx",
        "hinglish-swift/tokens.txt": speech / "hinglish-swift/tokens.txt",
        "silero-vad/silero_vad.onnx": speech / "vad/silero_vad.onnx",
        "speaker-segmentation/model.onnx": speech / "speaker-segmentation/model.onnx",
        "speaker-embedding/campplus_en_voxceleb.onnx": speech / "speaker-embedding/campplus_en_voxceleb.onnx",
        "embeddinggemma-2-text/embeddinggemma-2-text-270m.litertlm": ai / "embeddinggemma-2-text-270m.litertlm",
        "gemma-4-e2b/gemma-4-E2B-it.litertlm": ai / "gemma-4-E2B-it.litertlm",
    }
    for target, source in files.items():
        print(target, private_copy(source, f"files/models/{target}"), flush=True)
    # The made-up Hindi sentence the app checks itself with, said three times with a second of silence between.
    sentence = (REPO / "speech/src/main/resources/app/trace/speech/selfcheck-hi.pcm").read_bytes()
    clip = REPO / "build/trial-hindi.wav"
    with wave.open(str(clip), "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(16000)
        w.writeframes((sentence + bytes(32000)) * 3)
    print("clip", private_copy(clip, f"files/voice/{clip.name}"))


def frames():
    out = shell(f"dumpsys gfxinfo {PACKAGE}")
    total = int(re.search(r"Total frames rendered: (\d+)", out).group(1))
    late = int(re.search(r"Janky frames: (\d+)", out).group(1))
    p = {n: int(re.search(rf"{n}th percentile: (\d+)ms", out).group(1)) for n in (50, 90, 95, 99)}
    return {"frames": total, "late_percent": round(100 * late / max(total, 1), 1), "ms": p}


def scroll(rounds, size):
    w, h = size
    shell(f"dumpsys gfxinfo {PACKAGE} reset")
    for _ in range(rounds):
        up = f"input swipe {w // 2} {int(h * .75)} {w // 2} {int(h * .35)} 120"
        down = f"input swipe {w // 2} {int(h * .35)} {w // 2} {int(h * .75)} 120"
        act("; sleep 0.5; ".join([up] * 4 + [down] * 4))
    time.sleep(0.7)
    return frames()


def measure(args):
    if not STATE.exists():
        sys.exit("Fill it first: python scripts/trace-test.py fill")
    ready()
    thermal = cool()
    size = screen_size()
    starts = []
    for i in range(STARTS + 1):
        shell(f"am force-stop {PACKAGE}")
        time.sleep(0.8)
        out = shell(f"am start -W -n {MAIN}")
        if i:  # the first one also fills Android's own caches: left out
            starts.append(int(re.search(r"TotalTime: (\d+)", out).group(1)))
        time.sleep(0.8)
    time.sleep(1.5)
    home = scroll(2, size)
    open_long_conversation()
    conversation = scroll(2, size)
    shell(f"am force-stop {PACKAGE}")
    temperature = re.search(r"temperature: (\d+)", shell("dumpsys battery"))
    row = {
        "label": args.label, "at": time.strftime("%Y-%m-%d %H:%M:%S"), "open_ms": round(statistics.median(starts)),
        "open_all": starts, "home": home, "conversation": conversation,
        "battery_c": int(temperature.group(1)) / 10 if temperature else None, "thermal_status": thermal,
    }
    with RESULTS.open("a", encoding="utf-8") as f:
        f.write(json.dumps(row) + "\n")
    print(json.dumps(row, indent=1))


def open_long_conversation():
    """From a fresh Home, by its id: after many runs its card lies too far down to scroll to."""
    home()
    open_note(rows(f"SELECT id FROM notes WHERE title = '{LONG}'")[0][0])
    for _ in range(10):
        if "ConversationActivity" in shell("dumpsys activity activities | grep topResumedActivity"):
            time.sleep(1.5)
            return
        time.sleep(0.5)
    raise Unexpected("the long conversation didn't open")


# ---- check: walks through the screens like a person would ----

def words_in(raw, package=PACKAGE):
    """What `uiautomator dump` answered -> [(text or description, centre x, centre y)], top to bottom; None = no answer.
    Only Trace test's own: whatever else is on the screen is the user's."""
    import xml.etree.ElementTree as ET
    if "<hierarchy" not in raw:
        return None
    tree = ET.fromstring(raw[raw.index("<hierarchy"):raw.rindex("</hierarchy>") + len("</hierarchy>")])
    found = []
    for n in tree.iter("node"):
        if n.get("package", package) != package:
            continue
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]")))
        for label in {n.get("text"), n.get("content-desc")} - {None, ""}:
            found.append((label, (x1 + x2) // 2, (y1 + y2) // 2))
    return found


def moving_nodes():
    """The same, asked from Trace test itself: works while something moves (a recording, an answer being written)."""
    return [(w, (x1 + x2) // 2, (y1 + y2) // 2) for w, x1, y1, x2, y2 in json.loads(helper("screen"))]


def nodes():
    """Everything on screen: [(text or description, centre x, centre y)], top to bottom."""
    for _ in range(2):
        try:
            raw = devfiles.run("exec-out", "uiautomator", "dump", "/dev/tty", timeout=20).stdout.decode("utf-8", errors="replace")
        except subprocess.TimeoutExpired:  # it hung for over a minute once
            continue
        found = words_in(raw)
        if found is not None:
            return found
    return moving_nodes()  # something never stood still


class Unexpected(Exception):
    pass


def find(label, seen=None):
    seen = nodes() if seen is None else seen
    return next((n for n in seen if n[0] == label), None) or next((n for n in seen if label.lower() in n[0].lower()), None)


def expect(*labels, seconds=8):
    """Waits until every label is on screen."""
    end = time.time() + seconds
    while True:
        seen = nodes()
        missing = [x for x in labels if not find(x, seen)]
        if not missing:
            return seen
        if time.time() > end:
            raise Unexpected(f"not on screen: {missing}. There is: {[n[0][:40] for n in seen][:14]}")


def press_at(x, y, hold=False):
    act(f"input swipe {x} {y} {x} {y} 800" if hold else f"input tap {x} {y}")
    time.sleep(0.6)


def tap(label, hold=False, seen=None):
    """Presses [label]. [seen] = what a call just before found on screen: reading the screen again takes 2-3 seconds."""
    at = find(label, seen or []) or find(label, expect(label))
    press_at(at[1], at[2], hold)


def write(text):
    if not re.fullmatch(r"[A-Za-z0-9 *.,:?-]+", text):
        raise ValueError(f"can't type {text!r} on the phone")  # also: nothing the phone's shell could take for a command
    act("input text '" + text.replace(" ", "%s") + "'")
    time.sleep(0.4)


def back():
    act("input keyevent BACK")
    time.sleep(0.6)


def home():
    """Trace test, freshly opened. Also not during a call: it would cover the call's own screen."""
    nobody_touches()
    ready()
    shell(f"am force-stop {PACKAGE}")
    shell(f"am start -W -f 0x10008000 -n {MAIN}")  # new task, emptied: a Settings page left on top would come back with it
    seen = expect("More options")
    for _ in range(2):  # from 5 in the morning a card with tasks lies on top of the notes; "On this day" may be there too
        if not find("Hide until tomorrow", seen):
            break
        tap("Hide until tomorrow", seen=seen)
        seen = expect("More options")


def menu_screens():
    """Every item of ⋮ and of Settings that only opens a screen or a window. The ones that open Android's file picker or need a
    password are left out."""
    done = []
    for item in ("Timeline", "Requests from messages", "Chat with Gemma"):
        expect("More options")
        menu(item)
        done.append(opened(item))
    menu("Settings")
    for item in ("Morning & digest", "Auto-import screenshots", "My fixes", "Models", "Colours", "App lock", "Automatic backups",
                 "Answer ratings", "Error log"):
        rows_seen = scroll_to(item, times=4)
        tap(item, seen=rows_seen)
        done.append(opened(item, rows_seen))
    scroll_to("Backup problems", times=4)  # the last notification
    back()
    return ", ".join(done)


def opened(item, before=()):
    """[item]'s own page or window is there, not still the list [before]; closes it again."""
    page = expect(item.split(" ")[0])
    if len(page) < 2 or same_place(before, page):
        raise Unexpected(f"{item} opened nothing, or an empty page")
    back()
    return item


def people_and_tasks():
    bar = expect("Tasks", "People")
    tap("People", seen=bar)
    expect("Priya")
    back()
    tap("Tasks", seen=bar)
    expect("Add task")
    back()
    return "People and Tasks open"


NOTE = time.strftime("kite %H%M%S")  # a new one every run, so an old note is never mistaken for it


def write_undo_redo():
    tap("New note")
    tap("Text note")
    write(NOTE)
    tap("Save", seen=expect(NOTE))
    tap(NOTE)
    tap("Edit note")
    write(" flies")
    tap("Undo", seen=expect("flies", "Undo"))
    if find("flies"):
        raise Unexpected("Undo left the text")
    tap("Redo")
    expect("flies")
    back()  # leaves writing: this is what saves it
    back()
    expect(NOTE + " flies")
    return "saved, changed, undone, redone"


def find_it():
    home()
    tap("Search notes")
    write(NOTE)
    expect(NOTE + " flies")
    return "the changed note is found, after a forced close"


def delete_with_undo():
    home()
    tap(NOTE, hold=True)
    tap("Delete")
    tap("Undo")
    expect(NOTE)
    return "deleted and brought back"


def long_conversation():
    home()
    open_long_conversation()
    return "opens"


def check(_):
    return group(menu_screens, people_and_tasks, write_undo_redo, find_it, delete_with_undo, long_conversation)


# ---- running a group of checks, and leaving the phone as it was ----

CHANGED = {  # what a run sets -> what it is on the user's phone if we ever lose track (docs/PHONE.md)
    ("global", "stay_on_while_plugged_in"): ("3", "0"),
    ("system", "screen_off_timeout"): ("1800000", "60000"),  # "stay on" stops counting while the battery check unplugs
    ("global", "heads_up_notifications_enabled"): ("0", "1"),  # a message sliding in over a button would get the tap
    ("system", "accelerometer_rotation"): ("0", "0"),
    ("system", "user_rotation"): ("0", "0"),
}


def borrow_settings():
    """Writes down the phone's own settings, then changes them for the run."""
    if SETTINGS.exists():
        print("The last run was cut off: its settings are put back at the end of this one.")
    else:
        own = {f"{table} {name}": shell(f"settings get {table} {name}").strip() for table, name in CHANGED}
        SETTINGS.parent.mkdir(exist_ok=True)
        SETTINGS.write_text(json.dumps(own))
    for (table, name), (ours, _) in CHANGED.items():
        shell(f"settings put {table} {name} {ours}")


def put_back():
    """Battery, stay-on, screen time-out, pop-ups and rotation as they were. Never stops halfway; True if all are back."""
    try:
        own = json.loads(SETTINGS.read_text())
    except (OSError, ValueError):
        own = {f"{table} {name}": usual for (table, name), (_, usual) in CHANGED.items()}
    wrong = []
    try:
        shell("dumpsys battery reset", check=False)
    except Exception as e:  # noqa: BLE001  (a cable pulled out must not keep the rest from being tried)
        wrong.append(f"battery ({e})")
    for key, value in own.items():
        try:
            shell(f"settings delete {key}" if value == "null" else f"settings put {key} {value}", check=False)
            if shell(f"settings get {key}", check=False).strip() != value:
                wrong.append(f"{key} (was {value})")
        except Exception as e:  # noqa: BLE001
            wrong.append(f"{key} ({e})")
    if wrong:
        print("NOT put back:", ", ".join(wrong), "- connect the phone and run: python scripts/trace-test.py restore")
        return False
    SETTINGS.unlink(missing_ok=True)
    print("back as they were: battery, stay-on, screen time-out, pop-ups and rotation")
    return True


def group(*steps, cleanup=None):
    """[steps] one after another, each from a fresh Home; whatever happens, the phone gets its settings back."""
    ready()
    watch_for_a_finger()
    try:
        borrow_settings()
        return walk(*steps)
    finally:
        try:
            if cleanup:
                cleanup()
        finally:
            put_back()
            for watcher in FINGER:
                watcher.kill()
            FINGER.clear()


def about(decisions):
    """Which decisions a check belongs to: printed with it, so that a failure can be looked up."""
    def mark(step):
        step.decisions = decisions
        return step
    return mark


def crashes(since):
    """The first lines of a crash of Trace test since then, or None."""
    out = shell(f"logcat -b crash -d -T '{since}'", check=False)
    if "CrashedByAdbException" in out:  # `summary_while_closed` ends Trace that way itself
        return None
    return " | ".join(out.splitlines()[:8]) if PACKAGE in out else None


def cool_enough(limit=41.0, patience=900):
    """Waits while the battery is too warm: transcribing and Gemma heat the phone."""
    end = time.time() + patience
    while True:
        warm = re.search(r"temperature: (\d+)", shell("dumpsys battery"))
        if not warm or int(warm.group(1)) / 10 <= limit:
            return
        if time.time() > end:
            sys.exit(f"The phone stays warmer than {limit} C: stopped.")
        print(f"       {int(warm.group(1)) / 10} C: waiting until it's {limit} C or less", flush=True)
        time.sleep(30)


def walk(*steps):
    now = lambda: shell("date '+%m-%d %H:%M:%S.000'").strip()
    since, bad, crashed = now(), 0, False
    home()
    for step in steps:
        cool_enough()
        began, name = time.time(), step.__name__
        if hasattr(step, "decisions"):
            name += f" (Decision {step.decisions})"
        try:
            said, good = step(), True
        except Unexpected as e:
            said, good = str(e), False
        except Exception as e:  # noqa: BLE001  (a mistake in one check: say so, and go on with the next)
            said, good = f"the check itself broke: {type(e).__name__}: {e}", False
        crash = crashes(since)
        if crash:
            said, good, crashed, since = f"TRACE TEST CRASHED: {crash} -- {said}", False, True, now()
        bad += not good
        print(f"{'OK    ' if good else 'FAILED'} {name}: {said} ({time.time() - began:.0f} s)", flush=True)
        if not good:
            home()  # the next step starts clean
    shell(f"am force-stop {PACKAGE}")
    print("all fine" if not bad else f"{bad} of {len(steps)} failed")
    return 2 if crashed else 1 if bad else 0


def this_install():
    """Changes with every install of Trace test."""
    return " ".join(re.findall(r"(?:versionCode|lastUpdateTime)=\S+(?: \d\S*)?", shell(f"dumpsys package {PACKAGE}"))[:2])


def run_group(name, args):
    steps = GROUPS[name]
    SOUND[0] = args.sound is True
    known = {s.__name__: s for s in steps}
    if unknown := [c for c in args.checks if c not in known]:
        sys.exit(f"No check {unknown} in {name}. There are: {', '.join(known)}")
    first = SET_UP.get(name, [])  # what the other checks of a group build on
    chosen = first + [known[c] for c in args.checks if known[c] not in first] if args.checks else steps
    if name == "first":
        FIRST.unlink(missing_ok=True)
        result = group(*steps)
        if result != 2 and "transcript" in PASSED:  # a wrong percentage or notice needn't hold up the rest
            FIRST.write_text(this_install())
        elif result == 2:
            print("STOP: Trace test crashed. Install nothing, run nothing else, tell the lead chat (Decision 862).")
        return result
    if not FIRST.exists() or FIRST.read_text() != this_install():
        sys.exit("Run this first: python scripts/trace-test.py first (it hasn't passed on this install)")
    return group(*chosen, cleanup=CLEAN_UP.get(name))


def rows(sql, base="trace"):
    """Reads one of Trace test's databases, copied through its PC door."""
    with tempfile.TemporaryDirectory() as folder:
        for name in (f"{base}.db", f"{base}.db-wal"):
            data = devfiles.read(f"databases/{name}")
            if data is not None:
                (Path(folder) / name).write_bytes(data)
        con = sqlite3.connect(Path(folder) / f"{base}.db")
        try:
            return con.execute(sql).fetchall()
        finally:
            con.close()


def add_clip():
    out = shell(f"am broadcast --include-stopped-packages -n {FILLER} --es audio trial-hindi.wav")
    if 'data="ok' not in out:
        raise Unexpected("the clip wasn't added: " + out.strip()[-200:])


def transcribe_clip():
    """Adds the made-up Hindi clip as a new conversation and waits until the app has transcribed it."""
    before = rows("SELECT IFNULL(MAX(id), 0) FROM notes")[0][0]
    add_clip()
    home()  # opening Trace starts the transcription
    for _ in range(40):
        time.sleep(3)
        done = rows(f"SELECT text FROM notes WHERE id > {before} AND type = 'CONVERSATION' AND transcriptPending = 0")
        if done:
            said = done[0][0].replace("\n", " / ")
            if said.count("svaad accha hai") != 3 and said.count("स्वाद अच्छा है") != 3:
                raise Unexpected(f"transcribed, but not what was said: {said!r}")
            scored = rows("SELECT COUNT(wordScores), COUNT(*) FROM conversation_segments WHERE noteId = "
                          "(SELECT MAX(id) FROM notes WHERE type = 'CONVERSATION')")[0]
            return f"{said} - lines with word scores: {scored[0]} of {scored[1]} (none is right when unsure words is off)"
    raise Unexpected("no transcript after 2 minutes")


def ask_gemma():
    """One question whose answer is in the made-up notes (a demo at 3 pm)."""
    home()
    tap("Ask")
    tap("Ask anything", seen=expect("Ask anything", seconds=20))
    write("what time is the demo with Mr Rao")
    tap("Ask")
    began = time.time()
    while time.time() - began < 150:
        time.sleep(4)
        try:
            page = nodes()  # while it's thinking, the moving shape can keep the screen from standing still
        except Unexpected:
            continue
        answer = [n[0] for n in page if re.search(r"\b(3|15:00|teen)\b", n[0]) and "demo" in n[0].lower()]
        if answer and not find("Stop answering", page):
            return f"{answer[0][:200]!r} after {time.time() - began:.0f} s"
    raise Unexpected(f"no answer with the time in it. On screen: {[n[0][:80] for n in page][:14]}")


def try_models(_):
    """Transcription and Ask, for real. Needs `models` once; about 3 minutes with the screen on."""
    return group(transcribe_clip, ask_gemma)


# ---- the phone checks: small helpers ----

OPEN_NOTE = "app.trace.android.reminders.OPEN_NOTE"  # Reminders.kt, NewNoteShortcut.kt
NEW_NOTE = "app.trace.android.NEW_NOTE"
LISTENER = f"{PACKAGE}/app.trace.android.watcher.RequestListenerService"
MIC = f"{PACKAGE} android.permission.RECORD_AUDIO"
SHELF = "What is on which shelf"  # TrialNotes.kt: a note of 70 lines
SHELF_CARD = "What is on which shelf"  # its own title, on the source card in Ask (decision 926)
FAR_TALK, FAR_NOTE = "zardozi", "quillfork"  # TrialNotes.kt: far down in the long conversation, and in that note
SENTENCE = re.compile("svaad accha hai|स्वाद अच्छा है")
STAMP = time.strftime("%H%M%S")  # in every note a run writes, so an old one is never mistaken for it


def helper(what, timeout=60, **extras):
    """Asks TrialNotesReceiver.kt for something; its answer without the "ok ". Texts, numbers and nothing else."""
    said = " ".join(f"--ei {k} {v}" if isinstance(v, int) else f"--es {k} '{v}'" for k, v in extras.items())
    out = shell(f"am broadcast --include-stopped-packages -n {FILLER} --es do {what} {said}".strip(), timeout=timeout)
    return answer_of(out)


def answer_of(out):
    said = re.search(r'data="(.*)"', out, re.S)
    if not said or not said.group(1).startswith("ok"):
        raise Unexpected("Trace test's helper answered: " + (said.group(1) if said else out.strip())[-300:])
    return said.group(1)[3:]


def notices():
    """Trace test's own notifications: [{title, text, lockScreen, public, channel, actions}]."""
    return json.loads(helper("notices"))


def wait_for(look, seconds, what, every=3.0):
    """Asks [look] again and again until it answers something."""
    end = time.time() + seconds
    while True:
        found = look()
        if found:
            return found
        if time.time() > end:
            raise Unexpected(f"{what}: not after {seconds} s")
        time.sleep(every)


def notice(part, seconds=60):
    return wait_for(lambda: next((n for n in notices() if part in (n.get("title") or "")), None), seconds, f"notification \"{part}\"")


def percent():
    """How far the transcription is, from its own notification; None when there is none."""
    return percent_in(notices())


def percent_in(shown):
    found = [re.search(r"Transcribing conversation… (\d+)%", n.get("text") or "") for n in shown]
    return next((int(f.group(1)) for f in found if f), None)


@functools.lru_cache(maxsize=None)
def screen_size():
    return tuple(int(x) for x in re.findall(r"(\d+)x(\d+)", shell("wm size"))[-1])


def swipe_up(times=1):
    """Slowly, so that nothing slides on afterwards."""
    hide_keyboard()
    w, h = screen_size()
    for _ in range(times):
        act(f"input swipe {w // 2} {int(h * .7)} {w // 2} {int(h * .35)} 600")
        time.sleep(0.5)


def hide_keyboard():
    if "mInputShown=true" in shell("dumpsys input_method"):
        back()


def top():
    """The screen in front, without the package: "ui.NoteActivity"."""
    found = re.search(r"topResumedActivity=.*? (\S+)/(\S+)", shell("dumpsys activity activities"))
    if not found:
        return "?"
    return found.group(2).replace("app.trace.android", "").lstrip(".") if found.group(1) == PACKAGE else found.group(1)


def on_top(name, seconds=6):
    wait_for(lambda: name in top(), seconds, f"{name} in front (it is {top()})", every=0.5)


def same_place(before, after):
    """Is most of what was on screen still there, at the same height?"""
    now = {}
    for label, _, y in after:
        now.setdefault(label, []).append(y)
    kept = sum(any(abs(y - other) < 60 for other in now.get(label, [])) for label, _, y in before)
    return bool(before) and kept >= 0.7 * len(before)


def in_the_middle(seen, labels):
    """The first of [labels] that isn't under a bar at the top or the bottom."""
    h = screen_size()[1]
    return next((n for n in seen if n[0] in labels and .2 * h < n[2] < .75 * h), None)


def titles(where="1"):
    """What lists call each note: its title, or its first line if it has none."""
    return {(title or text or "").strip().split("\n")[0] for title, text in rows(f"SELECT title, text FROM notes WHERE {where}")} - {""}


def note_id(text):
    """The newest note with these words."""
    found = rows(f"SELECT MAX(id) FROM notes WHERE text LIKE '%{text}%' OR title LIKE '%{text}%'")[0][0]
    if not found:
        raise Unexpected(f"no note with {text!r} in the database")
    return found


def text_of(note):
    return (rows(f"SELECT text FROM notes WHERE id = {note}") or [("",)])[0][0]


def open_from_outside(extra):
    """What a widget, a tile and a reminder do: MainActivity with new task + clear top + single top."""
    act(f"am start -n {MAIN} -f 0x34000000 {extra}")
    time.sleep(1.5)


def open_note(note):
    open_from_outside(f"--el {OPEN_NOTE} {note}")


def new_note(text):
    """Writes a note from Home; its id. Begin with a capital: the keyboard makes the first letter one anyway."""
    tap("New note")
    tap("Text note")
    write(text)
    tap("Save", seen=expect(text))
    hide_keyboard()
    return wait_for(lambda: rows(f"SELECT MAX(id) FROM notes WHERE text = '{text}'")[0][0], 10, "the note in the database", every=1)


def search(words):
    home()
    tap("Search notes")
    write(words)


def menu(item):
    """An item of Home's ⋮ menu, scrolled to if it's further down."""
    tap("More options")
    seen = nodes()
    if not find(item, seen):
        w, h = screen_size()
        act(f"input swipe {int(w * .75)} {int(h * .6)} {int(w * .75)} {int(h * .25)} 500")
        time.sleep(0.5)
        seen = nodes()
    tap(item, seen=seen)


def setting(item):
    """A row of Home ⋮ → Settings."""
    menu("Settings")
    tap(item, seen=scroll_to(item, times=4))


def scroll_to(label, times=10):
    for _ in range(times):
        seen = nodes()
        if find(label, seen):
            return seen
        swipe_up()
    raise Unexpected(f"{label!r} isn't on this screen, also not further down")


def must(true, otherwise):
    if not true:
        raise Unexpected(otherwise)


def forget_speech():
    """Deletes the conversations made of the one sentence. Else Gemma starts on their summaries whenever Trace opens."""
    helper("forget-speech")


def waiting():
    return rows("SELECT COUNT(*) FROM notes WHERE transcriptPending = 1")[0][0]


# ---- first: the native progress call that never ran on a phone ----

PERCENTS, PASSED = [], set()


@about("862, 860")
def transcript_arrives():
    PASSED.clear()
    PERCENTS.clear()
    since = shell("date '+%m-%d %H:%M:%S.000'").strip()
    note = int(helper("speech", seconds=180))
    home()  # opening Trace starts it

    def look():
        now = percent()
        if now is not None:
            PERCENTS.append(now)
        elif crashes(since):
            raise Unexpected("Trace test closed while transcribing")
        return rows(f"SELECT 1 FROM notes WHERE id = {note} AND transcriptPending = 0") if now is None or now > 85 else None
    wait_for(look, 420, "the transcript of 3 minutes", every=1.5)
    heard = len(SENTENCE.findall(text_of(note).replace("\n", " ")))
    must(heard >= 28, f"only {heard} of about 32 sentences are in the transcript")
    PASSED.add("transcript")
    return f"3 minutes transcribed, {heard} of about 32 sentences word for word"


@about("862")
def percentage_climbs():
    must(PERCENTS, "no percentage was ever shown")
    steps = list(dict.fromkeys(PERCENTS))
    must(PERCENTS == sorted(PERCENTS), f"it went back: {steps}")
    must(len(steps) >= 5, f"it hardly moved: {steps}")
    return " ".join(f"{p}%" for p in steps)


@about("863")
def notice_opens_the_conversation():
    seen = notice("Transcript ready")
    must(re.search(r"Recorded .*3:\d\d long", seen["text"] or ""), f"it says {seen['text']!r}")
    must(not SENTENCE.search(json.dumps(seen, ensure_ascii=False)), "words of the talk are in the notification")
    must(seen["lockScreen"] == 0, "it isn't marked private for the lock screen")
    helper("press", title="Transcript ready")
    on_top("ConversationActivity")
    forget_speech()
    return f"{seen['text']!r}, private, and it opens the conversation"


# ---- search: results open at the line (850-853) ----

@about("850")
def typing_survives_a_forced_close():
    new_note(f"Paper lamp {STAMP}")
    tap(f"Paper lamp {STAMP}")
    tap("Edit note")
    write(" test")
    time.sleep(2.5)
    home()  # closes Trace by force first
    expect(f"Paper lamp {STAMP} test")
    return "typed, closed by force 2.5 seconds later: still there"


@about("851")
def far_line_of_a_conversation():
    search(FAR_TALK)
    tap(LONG)
    on_top("ConversationActivity")
    expect(FAR_TALK)
    hide_keyboard()
    back()
    expect(LONG)
    must(find(FAR_TALK), "Back didn't return to the search")
    return "line 300 of 345 is on screen; Back shows the search"


@about("851")
def far_line_of_a_note():
    search(FAR_NOTE)
    tap(SHELF)
    on_top("NoteActivity")
    seen = expect(FAR_NOTE)
    # A typed note can be one single text for Android, so "it's there" proves little: the top has to be scrolled away.
    must(not find(SHELF, [n for n in seen if n[0] == SHELF]), "the note opened at its top, not at line 55")
    return "opened further down, its title scrolled away"


@about("851")
def results_keep_their_place():
    search("riya")
    swipe_up(2)
    before = nodes()
    card = in_the_middle(before, titles())
    must(card, "no result with a title in the middle of the screen")
    tap(card[0], seen=[card])
    must("MainActivity" not in top(), f"{card[0]!r} didn't open")
    hide_keyboard()
    back()
    must(same_place(before, nodes()), "the results are at another place after Back")
    return f"opened {card[0]!r} further down and back: same place"


@about("851, 855")
def words_in_an_image():
    search("pillar")
    tap("Parking spot at the mall")
    expect("Hide text in image", "PILLAR C-17")
    return "the note opened with the image's text unfolded and on screen"


@about("852")
def find_in_a_conversation():
    home()
    open_long_conversation()
    tap("Find in this conversation")
    write("Goa")
    where = lambda: next((n[0] for n in nodes() if re.fullmatch(r"\d+ of \d+", n[0])), None)
    first = wait_for(where, 8, "\"1 of N\"", every=0.5)
    tap("Next match")
    second = where()
    tap("Previous match")
    must(first != second and where() == first, f"{first} -> next {second} -> back {where()}")
    hide_keyboard()
    if find("Close find"):
        back()
    must(not find("Close find"), "Back didn't close the find box")
    on_top("ConversationActivity")
    return f"{first}, then {second}, then {first}; Back closed the box and not the conversation"


@about("853")
def searched_note_stays_open():
    home()
    word = f"mango{STAMP}"
    note = new_note(f"Basket {word}")
    search(word)
    tap(f"Basket {word}")
    tap("Edit note")
    act("input keyevent " + " ".join(["DEL"] * len(word)))
    time.sleep(2.5)
    on_top("NoteActivity")
    must(find("Undo"), "it isn't being edited any more")
    must(word not in text_of(note), "the word is still in the saved note")
    return "its searched word is deleted and saved, the note stayed open"


@about("853")
def found_task_opens_tasks():
    search("expense report")
    hide_keyboard()
    tap("Submit expense report")
    on_top("TasksActivity")
    expect("Submit expense report")
    back()
    on_top("MainActivity")
    expect("Submit expense report")
    return "Tasks opened with it on screen, Back is the search again (its colour is not checked)"


# ---- back: Back returns to where you were (854) ----

def there_and_back(screen, labels, swipes=1):
    """Scrolls the screen in front, opens a note from there, goes back."""
    swipe_up(swipes)
    for _ in range(6):
        before = nodes()
        row = in_the_middle(before, labels)
        if row:
            break
        swipe_up()
    must(row, f"no note to tap in {screen}")
    tap(row[0], seen=[row])
    must(any(x in top() for x in ("NoteActivity", "ConversationActivity")), f"{row[0]!r} didn't open a note: {top()}")
    back()
    on_top(screen)
    must(same_place(before, nodes()), f"{screen} is at another place after Back")
    return f"{row[0]!r} from {screen} and back: same place"


@about("854")
def from_tasks():
    home()
    tap("Tasks")
    return there_and_back("TasksActivity", titles("type = 'TEXT'"))


@about("854")
def from_the_timeline():
    home()
    menu("Timeline")
    return there_and_back("TimelineActivity", titles(), swipes=3)


@about("854")
def from_a_person():
    home()
    tap("People")
    tap("Priya")
    return there_and_back("PeopleActivity", titles("type = 'CONVERSATION'"), swipes=0)


@about("854, 284")
def from_a_related_note():
    home()
    open_note(note_id("Root canal"))
    on_top("NoteActivity")
    seen = scroll_to("Related", times=4)
    heading = find("Related", seen)
    names = titles()
    card = next((n for n in seen if n[2] > heading[2] and n[0] in names), None)
    must(card, "no related note is shown (the meaning-search model has to be imported, and its index ready)")
    tap(card[0], seen=[card])
    expect(card[0])
    back()
    expect("Related")
    return f"{card[0]!r} on top of the dentist note, Back is the dentist note"


@about("854, 336")
def bin_from_tasks():
    home()
    tap("Tasks")
    scroll_to("order brass hooks")
    tap("order brass hooks")
    if "NoteActivity" not in top():  # a done task's row can open the note itself
        tap("Open its note")
    on_top("NoteActivity")
    tap("Delete note")
    seen = expect("Note deleted", "Undo")
    on_top("TasksActivity")
    tap("Undo", seen=seen)
    wait_for(lambda: rows("SELECT 1 FROM notes WHERE title = 'Weekend jobs'"), 6, "the note back in the database", every=1)
    return "\"Note deleted\" showed on Tasks, and Undo brought it back"


@about("854, 850")
def turning_the_phone():
    home()
    text = f"Wooden boat {STAMP}"
    new_note(text)
    tap(text)
    tap("Edit note")
    write(" sails")
    shell("settings put system user_rotation 1")
    try:
        time.sleep(2)
        on_top("NoteActivity")
        seen = expect(text + " sails", "Undo")
    finally:
        shell("settings put system user_rotation 0")
    time.sleep(1.5)
    expect(text + " sails", "Undo")
    return "text and editing stayed, sideways and back"


@about("916")
def turning_a_conversation():
    home()
    open_note(note_id("Sprint check-in"))
    on_top("ConversationActivity")
    shell("settings put system user_rotation 1")
    try:
        time.sleep(2)
        on_top("ConversationActivity")
        expect("Find in this conversation")
    finally:
        shell("settings put system user_rotation 0")
    time.sleep(1.5)
    on_top("ConversationActivity")
    expect("Find in this conversation")
    return "the page stayed open, sideways and back"


@about("660")
def turning_with_an_open_task_dialog():
    home()
    title = f"Paint fence {STAMP}"
    tap("Tasks")
    tap("Add a task")
    write(title)
    tap("Add task")
    wait_for(lambda: rows(f"SELECT 1 FROM tasks WHERE title = '{title}'"), 6, "the task", every=1)
    hide_keyboard()
    tap(title, seen=[n for n in scroll_to(title) if n[0].startswith(title)])
    seen = expect("Cancel", "Save")
    tap(title, seen=[max((n for n in seen if n[0].startswith(title)), key=lambda n: n[1])])
    act("input keyevent MOVE_END")
    write(" blue")
    shell("settings put system user_rotation 1")
    try:
        time.sleep(2)
        on_top("TasksActivity")
        must(find(title + " blue"), f"sideways, the dialog or its text is gone: {[n[0][:40] for n in nodes()][:10]}")
    finally:
        shell("settings put system user_rotation 0")
    time.sleep(1.5)
    hide_keyboard()
    tap("Save", seen=expect(title + " blue", "Save"))
    wait_for(lambda: rows(f"SELECT 1 FROM tasks WHERE title = '{title} blue'"), 6, "the new words saved", every=1)
    return "dialog and typed words stayed, sideways and back, and were saved"


def leave_and_return():
    """The home key, then the app's icon: Android brings back the screen that was open."""
    act("input keyevent HOME")
    time.sleep(1.5)
    ready()
    shell(f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {MAIN}")
    time.sleep(1.5)


@about("67, 854")
def app_lock_and_back_to_the_same_screen():
    """The lock comes down over an open note and over Ask. Unlocked by switching Trace test's lock off, never with a PIN."""
    seen_locked = []
    for name, words in (("NoteActivity", "Root canal"), ("AskActivity", f"half a question {STAMP}")):
        home()
        if name == "NoteActivity":
            open_note(note_id("Root canal"))
        else:
            tap("Ask")
            tap("Ask anything")
            write(words)
        on_top(name)
        helper("lock")
        try:
            leave_and_return()
            locked = moving_nodes()  # Trace's own window: Android's fingerprint sheet lies on top
            seen_locked.append(bool(find("is locked", locked)) and not find(words, locked))
        finally:
            helper("notices")  # any question switches the lock off
        time.sleep(1)
        if "iometric" in shell("dumpsys window | grep mCurrentFocus"):
            back()  # closes Android's sheet
        on_top(name)
        expect(words)
    must(all(seen_locked), f"the lock hid the note / Ask: {seen_locked}")
    return "locked over a note and over Ask, nothing of them showing; after it the same screen, with the half question"


@about("416, 417")
def note_from_the_lock_screen():
    """The card itself, over the unlocked phone; the tile and the real lock screen aren't tried."""
    home()
    helper("lock-note")
    on_top("LockScreenNoteActivity")
    text = f"Bus ticket {STAMP}"
    write(text)
    tap("Save")
    wait_for(lambda: rows(f"SELECT 1 FROM notes WHERE text = '{text}'"), 8, "the note in the database", every=1)
    must("LockScreenNoteActivity" not in top(), "the card stayed open")
    return "written, saved, the card closed"


def picture_is_black(raw):
    """`screencap`'s answer (width, height, format, colours, then 4 bytes a pixel): is the middle of it all black?"""
    if len(raw) < 1000:
        return True  # Android refused
    w, h = (int.from_bytes(raw[i:i + 4], "little") for i in (0, 4))
    pixels = raw[len(raw) - w * h * 4:]
    return not any(any(pixels[(y * w + x) * 4 + c] for c in range(3)) for y in range(h // 4, h * 3 // 4, 7) for x in range(0, w, 11))


@about("854")
def screenshots_are_black():
    note = note_id("Root canal")
    helper("block-screenshots")
    home()
    open_note(note)
    take = lambda: picture_is_black(devfiles.run("exec-out", "screencap", timeout=60).stdout)
    in_front()
    blocked = take()
    helper("notices")  # any question to the helper switches the block off again
    home()
    open_note(note)
    in_front()
    must(not take(), "the picture is black with the block off too, so this proves nothing")
    must(blocked, "a screenshot of an open note shows the note")
    return "black with the block on, normal with it off"


@about("854, 850")
def opened_from_outside():
    """Exactly what the widget's note and the "New note" tile send; the tile itself isn't tapped."""
    home()
    text = f"Clay pot {STAMP}"
    mine = new_note(text)
    tap(text)
    tap("Edit note")
    write(" half")
    open_note(note_id("Root canal"))
    expect("Root canal")
    must(text_of(mine) == text + " half", f"the half-edited note was saved as {text_of(mine)!r}")
    open_from_outside(f"--ez {NEW_NOTE} true")
    on_top("MainActivity")
    must("mInputShown=true" in shell("dumpsys input_method"), "\"New note\" didn't open the keyboard")
    return "the other note opened, the edit was saved; \"New note\" opened the box with the keyboard"


# ---- ask and chat (850-855, older ones) ----

def asked(question, answer=None, seconds=150):
    """Types a question into the open Ask or Chat and waits for the end of the answer; the lines on screen."""
    chat = "ChatActivity" in top()
    box = "Ask Gemma anything" if chat else "Ask anything"
    tap(box, seen=expect(box, seconds=20))
    write(question)
    tap("Send" if chat else "Ask")
    time.sleep(3)

    def done():
        seen = moving_nodes()
        busy = any(re.match(r"Stop answering$|Stop$|Thinking…|Loading Gemma|Waiting for Gemma", n[0]) for n in seen)
        return None if busy else seen
    seen = wait_for(done, seconds, "the end of the answer")
    if answer:
        must(any(re.search(answer, n[0], re.I) for n in seen if n[0] != question), f"no {answer!r} in {[n[0][:80] for n in seen][:12]}")
    return seen


def open_ask():
    home()
    tap("Ask")
    on_top("AskActivity")


def memory():
    """What Trace test takes now, in MB; about 3,000 of it is Gemma."""
    return int(re.search(r"TOTAL PSS:\s+(\d+)", shell(f"dumpsys meminfo {PACKAGE}")).group(1)) // 1024


def shelf_answer():
    """Ask with an answer from the long typed note on screen; its source card."""
    if "AskActivity" not in top():
        open_ask()
    asked("which tool goes to the store room with the tall ladder", FAR_NOTE)
    hide_keyboard()
    for _ in range(4):
        card = find(SHELF_CARD, moving_nodes())
        if card:
            return card
        swipe_up()
    raise Unexpected("the long note isn't among the sources")


@about("855, 851")
def source_opens_at_its_line():
    card = shelf_answer()
    tap(card[0], seen=[card])
    on_top("NoteActivity")
    seen = expect(FAR_NOTE)
    must(not any(n[0] == SHELF for n in seen), "the note opened at its top")
    w, h = screen_size()  # the bar with Edit hides while the page moves down; a little back up shows it
    act(f"input swipe {w // 2} {int(h * .4)} {w // 2} {int(h * .55)} 400")
    tap("Edit note")
    expect("Undo")
    hide_keyboard()
    back()
    if "NoteActivity" in top():
        back()
    on_top("AskActivity")
    expect(FAR_NOTE)
    return "the source opened further down, could be edited, and Back shows the answer (the [1] in the text is not tapped)"


@about("855")
def answer_goes_on_behind_a_source():
    """A source can only be tapped once its own answer is done, so: the last answer's, while the next is written."""
    shelf_answer()
    tap("Ask anything")
    write("tell me everything about the Goa trip, the party and the wedding")
    tap("Ask")
    for _ in range(6):  # the list follows the new answer: scroll back to the last one's card
        card = find(SHELF_CARD, moving_nodes())
        if card:
            break
        w, h = screen_size()
        act(f"input swipe {w // 2} {int(h * .3)} {w // 2} {int(h * .6)} 300")
    must(card, "the last answer's source couldn't be reached while the next was being written")
    must(find("Stop answering", moving_nodes()), "the answer was done before its neighbour's source was tapped: run it again")
    tap(card[0], seen=[card])
    on_top("NoteActivity")
    before = highest = memory()
    began = time.time()
    while time.time() - began < 180:
        now = memory()
        highest = max(highest, now)
        if now < highest - 800:
            break
        time.sleep(8)
    freed = time.time() - began
    must(now < highest - 800, f"Gemma's memory wasn't freed in 3 minutes: {before} MB, then {now} MB")
    back()
    on_top("AskActivity")
    seen = nodes()
    must(not find("Stopped.", seen), "the answer was stopped")
    return f"the answer went on; memory {highest} -> {now} MB after {freed:.0f} s in the note"


@about("295, 556")
def turning_while_it_answers():
    open_ask()
    tap("Ask anything")
    write("tell me everything about the Goa trip, the party and the wedding")
    tap("Ask")
    time.sleep(4)
    must(find("Stop answering", moving_nodes()), "the answer was done before the phone turned: run it again")
    shell("settings put system user_rotation 1")
    try:
        time.sleep(3)
        on_top("AskActivity")
        h, w = screen_size()  # lying on its side
        act(f"input swipe {w // 2} {int(h * .7)} {w // 2} {int(h * .4)} 300")
    finally:
        shell("settings put system user_rotation 0")
    wait_for(lambda: not find("Stop answering", moving_nodes()), 150, "the end of the answer")
    seen = scroll_to("Good answer", times=6)  # below a long answer
    must(not find("Stopped.", seen), "the answer was stopped")
    return "turned sideways and back and scrolled while Gemma wrote; the answer was finished"


@about("899")
def low_memory_after_an_answer():
    open_ask()
    asked("what time is the demo with Mr Rao")
    hide_keyboard()
    back()
    on_top("MainActivity")
    before, process = memory(), shell(f"pidof {PACKAGE}").strip()
    must(before > 2000, f"Gemma wasn't kept for the minute: {before} MB")
    shell(f"am send-trim-memory {PACKAGE} RUNNING_CRITICAL")
    began = time.time()
    now = wait_for(lambda: (m := memory()) < before - 800 and m, 20, f"the memory falling from {before} MB", every=1)
    took = time.time() - began
    must(shell(f"pidof {PACKAGE}", check=False).strip() == process, "Trace test was closed")
    return f"{before} -> {now} MB within {took:.0f} s, Trace test stays open"


# ---- a picture in the chat, through Android's own picker ----

BILL = "local-audio/images-2026-12-10/bill-hi-photo.jpg"  # made up: scripts/make-ocr-test-images.py
ON_PHONE = "/sdcard/Pictures/trace-test-bill.jpg"
HALF = "Kul kitna"  # a question begun before the picture is picked


def bill_away():
    """Out of the phone's gallery again."""
    shell(f"rm -f {ON_PHONE}", check=False)
    shell(f"content call --uri content://media --method scan_file --arg {ON_PHONE}", check=False)


def picker_act(command):
    """[act], for the one screen here that isn't Trace test's own: Android's picker, opened by it."""
    guard = GUARD.replace(f'*" {PACKAGE}/"*)', '*[Pp]hoto[Pp]icker*)')
    must(guard != GUARD, "the picker's own guard is broken")
    nobody_touches()
    if "TRACE-DONE" not in shell(guard + f"if [ $ok = yes ]; then {command}; echo TRACE-DONE; fi", check=False):
        sys.exit("Not tapped: the photo picker wasn't in front.")


def pick_the_bill(meanwhile=None):
    """Opens the picker from the chat and picks the made-up bill: the only one of its minute, so never a real photo."""
    folders = [REPO, *REPO.parents]
    bill = next((f / BILL for f in folders if (f / BILL).exists()), None)
    must(bill, f"no {BILL}: make it with scripts/make-ocr-test-images.py")
    adb("push", str(bill), ON_PHONE)
    taken, stamp = shell(f"touch {ON_PHONE}; date -r {ON_PHONE} '+%-d %b %Y %-I:%M|%s'").strip().split("|")
    shell(f"content call --uri content://media --method scan_file --arg {ON_PHONE}")
    minute = int(stamp) // 60 * 60
    same = shell("content query --uri content://media/external/file --projection _id "
                 f"--where 'date_modified>={minute} AND date_modified<{minute + 60} AND media_type IN (1,3)'")
    must(same.count("Row:") == 1, "another picture is from this very minute, or the bill didn't get into the gallery: not picking")
    tap("Attach an image")
    picker = lambda: "photopicker" in shell("dumpsys activity activities | grep -m1 topResumedActivity=").lower()
    wait_for(picker, 10, "Android's photo picker", every=1)
    if meanwhile:
        meanwhile()
        wait_for(picker, 10, "Android's photo picker again", every=1)
    # Never print what's on this screen: the user's own photos are there.

    def only(label):
        raw = devfiles.run("exec-out", "uiautomator", "dump", "/dev/tty", timeout=25).stdout.decode("utf-8", errors="replace")
        found = [n for n in words_in(raw, "com.google.android.photopicker") or [] if n[0].startswith(label)]
        return found[0] if len(found) == 1 else None
    mine = wait_for(lambda: only(f"Photo taken on {taken}"), 15, "the made-up bill in the picker")
    picker_act(f"input tap {mine[1]} {mine[2]}")
    wait_for(lambda: only(f"Selected Photo taken on {taken}"), 10, "the bill, and only it, selected")
    done = wait_for(lambda: only("Done"), 5, "the picker's Done")
    picker_act(f"input tap {done[1]} {done[2]}")
    on_top("ChatActivity", seconds=15)


def closed_by_android():
    """What Android does when memory is short: Trace's process ends while the picker is in front of it."""
    before = shell(f"pidof {PACKAGE}").strip()
    picker_act("input keyevent HOME")  # only what isn't on screen can be closed this way
    time.sleep(1.5)
    shell(f"am kill {PACKAGE}")
    wait_for(lambda: shell(f"pidof {PACKAGE}", check=False).strip() != before, 10, "Trace test's process to end", every=1)
    ready()
    out = shell(f"am start -W -n {MAIN}")  # the same start as before: only brings its screens back to the front
    must("Error" not in out, f"Trace test didn't come back: {out.strip()[-150:]}")


@about("932")
def closed_behind_the_picker():
    home()
    menu("Chat with Gemma")
    on_top("ChatActivity")
    asked("What is the capital of Australia", "Canberra")
    tap("Ask Gemma anything")
    write(HALF)
    hide_keyboard()
    try:
        pick_the_bill(closed_by_android)
        seen = expect("Text read from image", seconds=30)
        for kept in ["Canberra", HALF]:
            must(find(kept, seen), f"{kept!r} is gone from the chat")
    finally:
        bill_away()
    return "answer, half a question and the picture are all there after Trace was closed behind the picker"


@about("372, 930")
def hindi_bill():
    if "ChatActivity" not in top() or not find("Text read from image"):
        home()
        menu("Chat with Gemma")
        tap("Ask Gemma anything")
        write(HALF)
        hide_keyboard()
        try:
            pick_the_bill()
            expect("Text read from image", seconds=30)
        finally:
            bill_away()
    tap(HALF)
    act("input keyevent MOVE_END")
    write(" dena hai?")
    tap("Send")
    time.sleep(3)
    seen = wait_for(lambda: (s := moving_nodes()) and not find("Stop", s) and find("Good answer", s) and s, 150, "the end of the answer")
    said = [n[0] for n in seen if re.search(r"1,?700\b", n[0])]
    must(said, f"no 1700 in {[n[0][:90] for n in seen][:14]}")
    return f"\"Kul kitna dena hai?\" about the photographed Hindi bill: {said[0][:120]!r}"


@about("970")
def price_on_a_tilted_bill():
    """The bill was photographed 3.5 degrees askew. Before Decision 970 the flour had the next row's price, 65."""
    if "ChatActivity" not in top() or not find("Kul kitna dena hai"):
        hindi_bill()
    asked("Aata kitne ka tha?", r"\b380\b")
    return "\"Aata kitne ka tha?\" about the same photo: 380, its own price"


@about("576")
def stop_in_the_chat():
    home()
    menu("Chat with Gemma")
    on_top("ChatActivity")
    tap("Ask Gemma anything")
    write("Write a very long story about a lighthouse")
    tap("Send")
    wait_for(lambda: find("Stop", moving_nodes()), 40, "the Stop button", every=1)
    time.sleep(3)
    tap("Stop", seen=moving_nodes())
    wait_for(lambda: find("Send", moving_nodes()), 15, "the Send button back", every=1)
    asked("What is the capital of Australia", "Canberra")
    return "stopped in the middle; the next question is answered"


@about("854, 855")
def bin_from_ask():
    card = shelf_answer()
    tap(card[0], seen=[card])
    on_top("NoteActivity")
    tap("Delete note")
    seen = expect("Note deleted", "Undo")
    on_top("AskActivity")
    tap("Undo", seen=seen)
    wait_for(lambda: rows(f"SELECT 1 FROM notes WHERE title = '{SHELF}'"), 6, "the note back in the database", every=1)
    return "\"Note deleted\" showed on Ask, and Undo brought it back"


@about("721")
def emoji_note():
    open_ask()
    asked("what did I write about the lullaby and the silver boat", "lullaby|boat|night")
    return "an answer about the note full of emoji, no crash"


@about("556, 102")
def leaving_mid_answer_then_summarizing():
    """Gemma is let go while it writes, and wanted again at once: this once closed Trace (signal 6)."""
    open_ask()
    tap("Ask anything")
    write("tell me everything about the Goa trip, the party and the wedding")
    tap("Ask")
    wait_for(lambda: find("Stop answering", moving_nodes()), 60, "an answer being written", every=1)
    hide_keyboard()
    back()
    on_top("MainActivity")
    open_note(rows("SELECT id FROM notes WHERE title = 'Goa trip planning'")[0][0])
    tap("More options")
    tap("Redo summary")
    time.sleep(25)
    must(shell(f"pidof {PACKAGE}", check=False).strip(), "Trace test isn't running any more")
    return "left Ask in the middle, asked for a summary at once, no crash"


def good_ratings():
    """How many answers "Answer ratings" says were good. Leaves that page open."""
    home()
    setting("Answer ratings")
    seen = nodes()
    count = next((m for n in seen if (m := re.search(r"(\d+) 👍", n[0]))), None)
    must(count or find("No ratings yet", seen), f"no count on the page: {[n[0][:50] for n in seen][:8]}")
    return int(count[1]) if count else 0


@about("585, 586")
def rating_an_answer():
    before = good_ratings()
    open_ask()
    asked("what time is the demo with Mr Rao")
    hide_keyboard()
    scroll_to("Good answer", times=4)
    tap("Good answer")
    expect("Saved: thanks")
    now = good_ratings()
    must(now == before + 1, f"{before} good ones before, {now} after")
    return "👍 saved, and counted under Answer ratings"


@about("735, 566")
def tasks_from_ask():
    open_ask()
    asked("what are my tasks for today", "from tasks", seconds=20)
    return "answered from Tasks at once"


@about("576, 725")
def chat_follows_up():
    home()
    menu("Chat with Gemma")
    on_top("ChatActivity")
    asked("What is the capital of Australia", "Canberra")
    asked("And how many people live there", "Canberra")  # it knows what "there" is; the number itself it may not know
    asked("What did I write about the tent", "Ask your notes instead")
    return "Canberra, then an answer about Canberra to \"there\", then the button to Ask"


# ---- record: the microphone, alone and during a transcription (861, 866) ----

SOUND = [False]  # --sound


def play_on_pc():
    """With --sound: the made-up Hindi sentence from the PC's own speaker, until the returned function is called."""
    if not SOUND[0]:
        return lambda: None
    sentence = (REPO / "speech/src/main/resources/app/trace/speech/selfcheck-hi.pcm").read_bytes()
    clip = REPO / "build/trial-hindi-loop.wav"
    with wave.open(str(clip), "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(16000)
        w.writeframes(sentence + bytes(32000))
    try:
        import winsound
        winsound.PlaySound(str(clip), winsound.SND_FILENAME | winsound.SND_ASYNC | winsound.SND_LOOP)
        return lambda: winsound.PlaySound(None, 0)
    except (ImportError, RuntimeError):
        return lambda: None


def loudness(name):
    """Of a recording in Trace test's voice folder: seconds, and the loudest sample as a percentage of full scale."""
    raw = devfiles.read(f"files/voice/{name}")
    must(raw, f"no recording {name}")
    samples = memoryview(raw[44:44 + (len(raw) - 44) // 2 * 2]).cast("h")
    return len(samples) / 16000, 100 * max(max(samples[::7], default=0), -min(samples[::7], default=0)) / 32768


def record(seconds):
    """Records a conversation, stopped by its notification's Stop button; (note id, what it sounds like)."""
    before = rows("SELECT IFNULL(MAX(id), 0) FROM notes")[0][0]
    home()
    menu("Record a conversation")
    quiet = play_on_pc()
    try:
        tap("Start recording")
        shown = notice("Recording conversation", 10)
        must("Stop" in shown["actions"], "its notification has no Stop button")
        time.sleep(seconds - 5)
        shown = notice("Recording conversation", 5)
        must("Stop" in shown["actions"], "the Stop button went away during the recording")
        helper("press", title="Recording conversation", action="Stop")
    finally:
        quiet()
    note, file = wait_for(lambda: rows(f"SELECT id, audioFile FROM notes WHERE id > {before} AND type = 'CONVERSATION' "
                                       "AND audioFile IS NOT NULL ORDER BY id DESC LIMIT 1"), 20, "the recording as a note")[0]
    length, loud = loudness(file)
    must(abs(length - seconds) < 15, f"{seconds} s recorded, {length:.0f} s saved")
    must(loud > 0.02, f"the recording is silent ({loud:.2f} %)")  # a quiet room is far above 0
    return note, f"{length:.0f} s, loudest {loud:.1f} %"


def recording_during_a_transcription(seconds):
    shell(f"pm grant {MIC}", check=False)
    home()
    first = int(helper("speech", seconds=300))
    home()
    wait_for(lambda: (percent() or 0) > 3, 60, "a running transcription", every=1)
    second, sound = record(seconds)
    after = wait_for(percent, 90, "the first transcription going on", every=1)
    wait_for(lambda: waiting() == 0, 300 + 2 * seconds, "both transcripts", every=5)
    heard = len(SENTENCE.findall(text_of(first).replace("\n", " ")))
    must(heard >= 48, f"the first transcript has only {heard} of about 53 sentences")
    words = len(text_of(second).split())
    forget_speech()
    return (f"recorded {sound}; the first went on at {after}% and has {heard} of about 53 sentences; the recording has "
            f"{words} words (0 is fine without --sound)")


@about("866")
def microphone_refused():
    shell(f"pm revoke {MIC}", check=False)
    shell(f"pm set-permission-flags {MIC} user-set user-fixed", check=False)  # = refused twice
    try:
        home()
        menu("Record a conversation")
        tap("Start recording")
        seen = expect("microphone", "Open settings")
        tap("Open settings", seen=seen)
        wait_for(lambda: "settings" in top(), 6, "Android's settings", every=0.5)
    finally:
        shell(f"pm clear-permission-flags {MIC} user-set user-fixed", check=False)
        shell(f"pm grant {MIC}", check=False)
    return "a message appeared, and \"Open settings\" opened Android's page (not touched)"


@about("861")
def one_minute_during_a_transcription():
    return recording_during_a_transcription(60)


@about("861, 860")
def six_minutes_during_a_transcription():
    """After 5 minutes the speech models leave memory: another path than the short one."""
    return recording_during_a_transcription(360)


@about("829, 865")
def voice_note():
    shell(f"pm grant {MIC}", check=False)
    before = rows("SELECT IFNULL(MAX(id), 0) FROM notes")[0][0]
    home()
    tap("New note")
    tap("Voice note")
    quiet = play_on_pc()
    try:
        time.sleep(12)
        tap("Stop and save", seen=moving_nodes())
    finally:
        quiet()
    look = lambda: rows(f"SELECT text, audioFile FROM notes WHERE id > {before} AND type = 'VOICE' AND transcriptPending = 0")
    text, file = wait_for(look, 60, "its transcript (is hinglish-swift there? see `models`)")[0]
    length, loud = loudness(file)
    must(loud > 0.02, "the recording is silent")
    return f"{length:.0f} s, loudest {loud:.1f} %, text {text[:80]!r}"


@about("864")
def redo_summary_keeps_the_old_one():
    note = rows("SELECT id FROM notes WHERE title = 'Goa trip planning'")[0][0]
    summary = lambda: rows(f"SELECT summary FROM notes WHERE id = {note}")[0][0]
    old = summary()
    home()
    open_note(note)
    on_top("ConversationActivity")
    tap("More options")
    since = shell("date '+%m-%d %H:%M:%S.000'").strip()
    tap("Redo summary")
    empty, began = 0, time.time()
    # From the app's log, not by comparing: Gemma often writes the very same summary again.
    while f"Conversation {note}: summary of" not in shell(f"logcat -d -s Trace:I -T '{since}'"):
        empty += not summary()
        if time.time() - began > 420:
            raise Unexpected("no new summary after 7 minutes")
        time.sleep(4)
    must(not empty and summary(), "the old summary was gone before the new one came")
    return f"the old one stayed until the new one came, after {time.time() - began:.0f} s{' (the same words)' if summary() == old else ''}"


# ---- resume: an interrupted transcription goes on (860) ----

@about("860, 862")
def goes_on_after_a_forced_close():
    home()
    helper("speech", timeout=120, seconds=1500, **{"as": "import"})
    reached = wait_for(lambda: (percent() or 0) > 52 and percent(), 900, "more than half of 25 minutes", every=5)
    home()  # closes Trace by force first
    again = wait_for(percent, 90, "the transcription going on", every=1)
    must(again >= 38, f"closed at {reached}%, it started again at {again}%")
    return f"imported 25 minutes, closed by force at {reached}%, went on at {again}%"


@about("860")
def and_ends_complete():
    home()
    wait_for(lambda: waiting() == 0, 900, "the end of the 25 minutes", every=8)
    note, text = rows("SELECT id, text FROM notes WHERE type = 'CONVERSATION' AND audioDurationMs BETWEEN 1450000 AND 1550000 ORDER BY id DESC LIMIT 1")[0]
    heard = len(SENTENCE.findall(text.replace("\n", " ")))
    last = rows(f"SELECT MAX(endMs) FROM conversation_segments WHERE noteId = {note}")[0][0]
    forget_speech()
    must(heard >= 240 and last > 1_450_000, f"{heard} of about 266 sentences, the last line ends at {last // 60000} min")
    return f"{heard} of about 266 sentences, up to the last minute, nothing missing at the joint"


# ---- background: Android writes a summary while Trace is closed (964) ----

@about("964")
def summary_while_closed():
    """Ends Trace while Gemma loads, then never opens it: the booked job has to write the longest conversation's summary."""
    note = rows(f"SELECT id FROM notes WHERE title = '{LONG}'")[0][0]
    home()
    open_note(note)
    on_top("ConversationActivity")
    tap("More options")
    since = shell("date '+%m-%d %H:%M:%S.000'").strip()
    tap("Redo summary")
    wait_for(lambda: PACKAGE in shell("dumpsys jobscheduler | grep -E 'JOB .*trace.android.trial/androidx.work'", check=False), 20, "a booked job", every=1)
    log = lambda: shell(f"logcat -d -s Trace:I -T '{since}'")
    must(f"Conversation {note}: summary of" not in log(), "the summary was written before Trace could be closed")
    act("input keyevent KEYCODE_HOME")
    time.sleep(1)
    shell(f"am crash {PACKAGE}")  # not force-stop: that would cancel the job too
    closed = time.time()
    time.sleep(5)
    must(not shell(f"pidof {PACKAGE}", check=False).strip(), "Trace test is still running")
    tries = lambda: re.findall(r"Background summaries, try \d+: [a-z ]+", log())
    wait_for(lambda: "nothing left" in " ".join(tries()), 50 * 60, "a summary written in the background", every=20)
    must(f"Conversation {note}: summary of" in log(), "the job ended without this summary")
    must("MainActivity" not in top(), "Trace test was opened")
    return f"written {(time.time() - closed) / 60:.0f} minutes after Trace was closed, without opening it ({'; '.join(tries())})"


# ---- correct: a conversation line by line (910-916) ----

CORRECTING = re.compile("Correct line by line|Go on correcting.*|Every line is checked")


def said_right(note):
    return rows(f"SELECT COUNT(*) FROM correction_events WHERE noteId = {note} AND beforeText = afterText")[0][0]


def correcting_button(note):
    """The conversation's page, scrolled to the button above its lines."""
    open_note(note)
    on_top("ConversationActivity")
    for _ in range(8):
        seen = nodes()
        if at := next((n for n in seen if CORRECTING.fullmatch(n[0])), None):
            return at
        swipe_up()
    raise Unexpected(f"no button to correct line by line. On screen: {[n[0][:40] for n in seen][:12]}")


def start_correcting(note):
    at = correcting_button(note)
    press_at(at[1], at[2])
    return expect("This line is right", "Skip")


def line_shown(note, seen):
    """The line being corrected: (id, its words in the field, x, y). Found by its time: the made-up talk repeats itself."""
    clock = next((m for n in seen if (m := re.search(r" · (?:(\d+):)?(\d+):(\d\d)$", n[0]))), None)
    must(clock, f"no line to correct: {[n[0][:40] for n in seen][:14]}")
    second = int(clock[1] or 0) * 3600 + int(clock[2]) * 60 + int(clock[3])
    line = rows(f"SELECT id FROM conversation_segments WHERE noteId = {note} AND startMs / 1000 = {second}")[0][0]
    hint = next(i for i, n in enumerate(seen) if n[0].startswith("Write what was said"))
    return line, *seen[hint - 1]  # the field is right above the hint


def type_at_the_end(field, words):
    press_at(field[2], field[3])
    act("input keyevent MOVE_END")
    write(words)


def corrected(line):
    return rows(f"SELECT correctedText FROM conversation_segments WHERE id = {line}")[0][0] or ""


@about("910, 911")
def line_by_line():
    home()
    note = note_id(LONG)
    seen, before = start_correcting(note), said_right(note)
    first = line_shown(note, seen)
    tap("This line is right", seen=seen)
    wait_for(lambda: said_right(note) == before + 1, 8, "the line kept as right", every=1)
    seen = expect("This line is right", "Previous")
    second = line_shown(note, seen)
    must(second[0] != first[0], "it stayed on the same line")
    type_at_the_end(second, " zaroor")
    seen = expect("Save & next", "Discard")
    bottom = find("Save & next", seen)[2]
    tap("Save & next", seen=seen)
    wait_for(lambda: corrected(second[0]).endswith(" zaroor"), 8, "the corrected line", every=1)
    third = line_shown(note, expect("This line is right"))
    must(third[0] not in (first[0], second[0]), "it didn't go on to the next line")
    must(bottom < .75 * screen_size()[1], f"Save & next was at {bottom}: under the keyboard?")
    return "one line said right, the next one corrected, each time on to the next; the buttons stay above the keyboard"


@about("331, 911")
def half_a_word_survives():
    home()
    note = note_id(LONG)
    line = line_shown(note, start_correcting(note))
    type_at_the_end(line, " aadh")
    words = line[1] + " aadh"
    shell("settings put system user_rotation 1")
    try:
        time.sleep(2)
        must(find(words) or find(words, moving_nodes()), "sideways, the half word is gone")
    finally:
        shell("settings put system user_rotation 0")
    time.sleep(1.5)
    helper("lock")
    try:
        leave_and_return()
        must(not find(words, moving_nodes()), "the lock didn't hide the line")
    finally:
        helper("notices")
    time.sleep(1)
    if "iometric" in shell("dumpsys window | grep mCurrentFocus"):
        back()
    expect(words, "Save & next")
    hide_keyboard()
    back()
    must(not find("Save & next"), "Back didn't lead to the transcript")
    home()  # closes Trace
    open_note(note)
    tap("Save", seen=[n for n in expect("Who said this?", words) if n[0] == "Save"])
    wait_for(lambda: corrected(line[0]) == words, 8, "the half-typed line, saved", every=1)
    said = correcting_button(note)[0]
    must(said.startswith("Go on correcting"), f"the button says {said!r}")
    return f"turned, locked and closed: still there, and saved from the Correct box. The button: {said!r}"


@about("911, 912")
def plays_by_itself_and_transcribed_again():
    note = int(helper("speech", seconds=30))
    ready_again = lambda: rows(f"SELECT 1 FROM notes WHERE id = {note} AND transcriptPending = 0")
    home()
    wait_for(ready_again, 150, "the clip's transcript")
    at = correcting_button(note)
    press_at(at[1], at[2])
    must(find("Pause", moving_nodes()), "the line doesn't play by itself")
    lines = rows(f"SELECT COUNT(*) FROM conversation_segments WHERE noteId = {note}")[0][0]
    seen, before = expect("This line is right"), said_right(note)
    tap("This line is right", seen=seen)
    wait_for(lambda: said_right(note) == before + 1, 8, "the line kept as right", every=1)
    back()
    tap("More options")
    tap("Transcribe again", seen=[n for n in expect("Transcribe again") if n[0] == "Transcribe again"])
    wait_for(lambda: not ready_again(), 20, "a new transcription", every=0.5)
    wait_for(ready_again, 150, "the new transcript")
    home()
    said = correcting_button(note)[0]
    must(said != "Correct line by line", f"after transcribing again nothing is checked any more: {said!r}")
    forget_speech()
    return f"it played by itself; after transcribing again ({lines} lines, 1 said right) the button says {said!r}"


@about("914")
def roman_is_remembered():
    home()
    open_note(note_id(LONG))
    if not find("देवनागरी", expect("Find in this conversation")):
        tap("Roman")
        expect("देवनागरी")
    home()
    open_note(note_id("Goa trip planning"))
    expect("देवनागरी")
    tap("देवनागरी")
    expect("Roman")
    home()
    open_note(note_id(LONG))
    seen = expect("Roman")
    must(not find("देवनागरी", seen), "it opened in Roman again")
    return "Roman, then Devanagari: the other conversation opened the same way"


@about("916")
def deleted_on_its_page_and_undone():
    note = note_id("Goa trip planning")
    # Without their ids (the first column): lines, names and history come back under new ones, on purpose (NoteDao).
    everything = lambda: [[row[1:] for row in rows(f"SELECT * FROM {table} WHERE {key} = {note} ORDER BY id")] for table, key in
                          (("notes", "id"), ("conversation_segments", "noteId"), ("conversation_speakers", "noteId"), ("correction_events", "noteId"))]
    home()
    start_correcting(note)
    tap("This line is right")
    time.sleep(1.5)
    helper("remind-note", note=note, seconds=7200)
    before = everything()
    must(before[2] and before[3], "this conversation has no names or no history to lose")
    home()
    open_note(note)
    expect("⏰")
    tap("More options")
    tap("Delete")
    tap("Delete", seen=[n for n in expect("Delete this conversation?") if n[0] == "Delete"])
    seen = moving_nodes()
    gone = not rows(f"SELECT 1 FROM notes WHERE id = {note}")
    tap("Undo", seen=seen)
    wait_for(lambda: rows(f"SELECT 1 FROM notes WHERE id = {note}"), 8, "the conversation again", every=1)
    time.sleep(1.5)
    after = everything()
    must(gone, "it was never deleted")
    changed = [(b, a) for old, new in zip(before, after) for b_row, a_row in zip(old, new) for b, a in zip(b_row, a_row) if b != a]
    must(before == after, f"not everything came back: {[len(b) for b in before]} rows before, {[len(a) for a in after]} after; "
                          f"different: {[(str(b)[:60], str(a)[:60]) for b, a in changed][:6]}")
    on_top("ConversationActivity")
    expect("⏰")
    return f"lines, names, history and the reminder came back ({[len(b) for b in before]} rows)"


# ---- settings: one Settings screen, reminders on cards (900-904) ----

@about("900, 901")
def settings_pages():
    home()
    return menu_screens()


@about("901")
def a_kind_of_notification():
    home()
    menu("Settings")
    tap("Transcripts", seen=scroll_to("Backup problems", times=4))
    time.sleep(1.5)
    where = top()  # Android's own page: nothing is tapped there
    must("settings" in where and "trace" not in where, f"it led to {where}")
    shell(f"am start -W -f 0x10008000 -n {MAIN}")
    return "Transcripts leads to Android's page for that kind"


@about("900")
def lock_over_settings():
    home()
    menu("Settings")
    expect("Morning & digest")
    helper("lock")
    try:
        leave_and_return()
        locked = moving_nodes()
    finally:
        helper("notices")
    must(find("is locked", locked) and not find("Morning & digest", locked), "Settings was readable over the lock")
    time.sleep(1)
    if "iometric" in shell("dumpsys window | grep mCurrentFocus"):
        back()
    on_top("SettingsActivity")
    expect("Morning & digest")
    return "the lock came first, then Settings again"


@about("904")
def reminder_on_a_card_changed_and_removed():
    home()
    text = f"Copper lamp {STAMP}"
    note = new_note(text)
    helper("remind-note", note=note, seconds=7200)
    for look in ("Show notes as a list", "Show notes as cards"):
        seen = expect(text, "Reminder ")
        if find(look, seen):
            tap(look, seen=seen)
            time.sleep(1)
            expect(text, "Reminder ")
            tap("Show notes as cards" if look.endswith("list") else "Show notes as a list")
            time.sleep(1)
    tap(text)
    chip = lambda: next((n[0] for n in nodes() if n[0].startswith("⏰")), None)
    old = wait_for(chip, 6, "the reminder on the note", every=1)
    tap("⏰")
    tap("Tomorrow morning", seen=expect("Remove reminder", "Tomorrow morning"))
    new = wait_for(lambda: (now := chip()) != old and now, 6, "another time", every=1)
    tap("⏰")
    tap("Remove reminder")
    wait_for(lambda: not chip(), 6, "no reminder", every=1)
    home()
    must(not find("Reminder ", [n for n in nodes() if "Tomorrow" in n[0]]), "Home still shows it")
    return f"on the card and in the list; {old!r} changed to {new!r}, then removed"


@about("904")
def turning_with_remind_me_open():
    home()
    title = f"Oil hinges {STAMP}"
    tap("Tasks")
    tap("Add a task")
    write(title)
    tap("Add task")
    wait_for(lambda: rows(f"SELECT 1 FROM tasks WHERE title = '{title}'"), 6, "the task", every=1)
    hide_keyboard()
    tap(title, seen=[n for n in scroll_to(title) if n[0].startswith(title)])
    seen = expect("Cancel", "Save")
    tap(title, seen=[max((n for n in seen if n[0].startswith(title)), key=lambda n: n[1])])
    act("input keyevent MOVE_END")
    write(" soon")
    hide_keyboard()
    tap("Remind me")
    expect("Pick a time")
    shell("settings put system user_rotation 1")
    try:
        time.sleep(2)
        expect("in 3 hours", "Cancel")  # on top of the task's window, where nothing says that
    finally:
        shell("settings put system user_rotation 0")
    time.sleep(1.5)
    tap("Cancel", seen=expect("Pick a time", "Cancel"))
    expect(title + " soon", "Save")
    return "the window and the changed title stayed, sideways and back"


# ---- turning: what survives turning the phone (904, 916, 991) ----

def sideways(look):
    """Turns the phone, runs [look] there, and turns it back whatever happens."""
    shell("settings put system user_rotation 1")
    try:
        time.sleep(2)
        return look()
    finally:
        shell("settings put system user_rotation 0")
        time.sleep(1.5)


@about("852, 991")
def turning_while_finding():
    home()
    open_long_conversation()
    tap("Find in this conversation")
    write("Goa")
    where = lambda: next((n[0] for n in nodes() if re.fullmatch(r"\d+ of \d+", n[0])), None)
    wait_for(where, 8, "\"1 of N\"", every=0.5)
    tap("Next match")
    tap("Next match")
    before = where()
    must(before and not before.startswith("1 "), f"it says {before!r} after two steps")
    there = sideways(where)
    must(there == before and where() == before, f"{before} -> sideways {there} -> back {where()}")
    return f"{before}, sideways and back"


@about("391, 991")
def turning_keeps_undo_after_a_merge():
    note = note_id("Goa trip planning")
    who = lambda: rows(f"SELECT startMs, speaker, correctedSpeaker FROM conversation_segments WHERE noteId = {note} ORDER BY startMs, id")
    before = who()
    home()
    open_note(note)
    for _ in range(6):
        seen = nodes()
        # Her name on a line, with the time after it: the one above the transcript shows only her lines.
        if chip := next((n for n, after in zip(seen, seen[1:]) if n[0] == "Priya" and re.fullmatch(r"\d+:\d\d", after[0])), None):
            break
        swipe_up()
    must(chip, "Priya isn't on the page")
    press_at(chip[1], chip[2])
    seen = expect("Merge into", "Cancel")
    tap("Me", seen=[max((n for n in seen if n[0] == "Me"), key=lambda n: n[2])])
    wait_for(lambda: who() != before, 8, "the merge", every=1)
    sideways(lambda: on_top("ConversationActivity"))
    for _ in range(6):
        if find("moved to"):
            break
        act("input swipe 540 900 540 1700 300")  # the bar is at the top of the page
        time.sleep(0.5)
    tap("Undo", seen=expect("moved to", "Undo"))
    wait_for(lambda: who() == before, 8, "every line's speaker as before", every=1)
    return "merged, turned, and Undo put every line back"


@about("916, 991")
def turning_after_an_undone_delete():
    note = note_id("Sprint check-in")
    home()
    open_note(note)
    tap("More options")
    tap("Delete")
    tap("Delete", seen=[n for n in expect("Delete this conversation?") if n[0] == "Delete"])
    tap("Undo", seen=moving_nodes())
    wait_for(lambda: rows(f"SELECT 1 FROM notes WHERE id = {note}"), 8, "the conversation again", every=1)
    time.sleep(1.5)
    for look in (lambda: sideways(nodes), nodes):
        seen = look()
        must(find("Find in this conversation", seen), f"the conversation is gone from the screen: {[n[0][:30] for n in seen][:8]}")
    return "the page stayed, sideways and back"


@about("660, 991")
def a_tasks_note_is_reachable_sideways():
    found = rows("SELECT title FROM tasks WHERE noteId IS NOT NULL AND done = 0 AND noteId IN (SELECT id FROM notes) ORDER BY id DESC LIMIT 1")
    must(found, "no open task from a note: run the group features first")
    title = found[0][0]
    home()
    tap("Tasks")
    tap(title, seen=[n for n in scroll_to(title) if n[0].startswith(title)])
    expect("Open its note", "Save")

    def look():
        for _ in range(4):
            if find("Open its note"):
                return True
            w, h = screen_size()
            act(f"input swipe {h // 2} {int(w * .6)} {h // 2} {int(w * .35)} 500")
            time.sleep(0.5)
        return False
    must(sideways(look), "sideways, \"Open its note\" can't be reached")
    tap("Cancel")
    return "sideways it scrolls into view"


@about("660, 992")
def a_long_list_keeps_its_place():
    home()
    tap("Tasks")
    swipe_up(3)
    top_line = lambda: {n[0][:40] for n in nodes()}
    before = top_line()
    must("Add a task" not in before, "the list is too short to scroll")
    sideways(lambda: None)
    after = top_line()
    must("Add a task" not in after and before & after, "it jumped to the top")
    return "still at the same tasks"


# ---- fixes: "Always fix this" also in voice notes (865) ----

@about("865")
def fix_reaches_a_voice_note():
    """In an "English meeting", because that uses the same speech model as voice notes: the same word comes out."""
    home()
    if rows("SELECT 1 FROM fixes LIMIT 1"):  # an earlier run's correction would already be in the new transcript
        setting("My fixes")
        on_top("FixListActivity")
        for _ in range(rows("SELECT COUNT(*) FROM fixes")[0][0]):
            seen = expect("Delete")
            tap("Delete", seen=[n for n in seen if n[0] == "Delete"])
        must(not rows("SELECT 1 FROM fixes LIMIT 1"), "an earlier run's fix couldn't be deleted")
    note = int(helper("speech", seconds=12, **{"as": "meeting"}))
    home()
    wait_for(lambda: rows(f"SELECT 1 FROM notes WHERE id = {note} AND transcriptPending = 0"), 120, "the meeting's transcript")
    line = rows(f"SELECT text FROM conversation_segments WHERE noteId = {note} ORDER BY startMs LIMIT 1")
    must(line, "no line in the transcript (is hinglish-swift there? see `models`)")
    words = re.findall(r"[A-Za-z]{4,}", line[0][0])
    must(words, f"no word in a-z in {line[0][0]!r}")
    wrong, right = max(words, key=len), "zaykedaar"
    open_note(note)
    on_top("ConversationActivity")
    tap(line[0][0][:25], hold=True)
    tap("Correct")
    seen = expect("Who said this?")
    tap(line[0][0][:25], seen=[n for n in reversed(seen)])
    act("input keycombination KEYCODE_CTRL_LEFT KEYCODE_A")
    write(re.sub(r"[^A-Za-z0-9 ]", "", line[0][0]).replace(wrong, right))
    tap("Save")
    seen = expect("Learned from your correction")
    if find("Always fix this", seen):  # not there when Trace does it by itself already
        tap("Always fix this", seen=seen)
        seen = expect("Lines you corrected yourself")
        tap(next((n[0] for n in seen if re.fullmatch(r"Always fix|Fix \d+ lines", n[0])), "Always fix"), seen=seen)
    voice = int(helper("speech", seconds=12, **{"as": "voice"}))
    wait_for(lambda: rows(f"SELECT 1 FROM notes WHERE id = {voice} AND transcriptPending = 0"), 90, "the voice note's text")
    text = text_of(voice)
    forget_speech()
    must(right in text.lower(), f"corrected {wrong!r} to {right!r}, the voice note says {text[:100]!r}")
    return f"{wrong!r} corrected to {right!r}: the next voice note has it too"


# ---- images: text recognition in the fast build ----

@about("829, 370")
def text_in_an_attached_image():
    home()
    note = new_note(f"Shop sign {STAMP}")
    said = helper("picture", timeout=90, note=note, text="BRASS KETTLE|SHOP 4711")
    must(said == "ATTACHED", f"attaching said {said}")
    search("kettle")
    tap(f"Shop sign {STAMP}")
    expect("Hide text in image", "KETTLE")
    return "attached (without Android's picker), read, found by its text"


@about("624, 854")
def ten_images_on_one_note():
    home()
    note = new_note(f"Shelf photos {STAMP}")
    for i in range(10):
        said = helper("picture", timeout=90, note=note, text=f"JAR {i + 1}|SPICES")
        must(said in ("ATTACHED", "NO_TEXT"), f"attaching image {i + 1} said {said}")  # reading text is another check's job
    count = rows(f"SELECT COUNT(*) FROM note_images WHERE noteId = {note}")[0][0]
    must(count == 10, f"{count} images in the database")
    open_note(note)
    seen = scroll_to("Tap to zoom")
    tap("Tap to zoom", seen=seen)
    expect("zoomable")
    back()
    on_top("NoteActivity")
    return "ten attached (without Android's picker), one opened full screen and closed with Back"


@about("829, 87")
def text_in_a_screenshot():
    home()
    said = helper("picture", timeout=90, text=f"TRAIN {STAMP}|PLATFORM 9")
    must(said == "ADDED", f"importing said {said}")
    search(f"platform {STAMP}")
    expect("PLATFORM 9")
    return "imported (without Android's picker), read, found"


# ---- widgets: Trace's two real widgets, in a box inside Trace test (410-414, 668) ----

def show_widgets():
    shell(f"appwidget grantbind --package {PACKAGE} --user 0")
    shell(f"am force-stop {PACKAGE}")
    helper("widgets")
    shell(f"am start -W -n {MAIN}")
    time.sleep(2)
    return expect("Today ·", "Mark done")


@about("668, 669, 829")
def tasks_widget():
    open_tasks = lambda: rows("SELECT COUNT(*) FROM tasks WHERE done = 0")[0][0]
    seen, before = show_widgets(), open_tasks()
    tap("Mark done", seen=seen)
    wait_for(lambda: open_tasks() == before - 1, 8, "the ticked task done in the database", every=1)
    header = find("Today ·", expect("Today ·"))
    tap(header[0], seen=[header])
    on_top("TasksActivity")
    return f"{header[0]!r}; its tick marked a task done, its title opened Tasks"


@about("410, 411, 829")
def note_widget():
    seen = show_widgets()
    newest = [t.split("\n")[0][:20] for (t,) in rows("SELECT COALESCE(title, text) FROM notes ORDER BY createdAt DESC LIMIT 2")]
    tap("New note", seen=seen)
    on_top("MainActivity")
    must("mInputShown=true" in shell("dumpsys input_method"), "\"Note\" didn't open the keyboard")
    shell(f"pm grant {MIC}", check=False)
    tap("Record a voice note", seen=show_widgets())
    wait_for(lambda: find("Cancel recording", moving_nodes()), 8, "a running voice note", every=1)
    tap("Cancel recording", seen=moving_nodes())
    seen = show_widgets()
    title = next((n for n in seen for t in newest if t and n[0].startswith(t)), None)
    must(title, f"neither of the two newest notes is on the widget: {newest}")
    tap(title[0], seen=[title])
    wait_for(lambda: "MainActivity" not in top(), 6, "the tapped note", every=0.5)
    return "\"Note\" opens the keyboard, \"Voice\" records, a title opens its note"


# ---- reminders ----

@about("661, 312, 829")
def task_reminder():
    task, title = rows("SELECT id, title FROM tasks WHERE done = 0 AND noteId IS NULL ORDER BY id DESC LIMIT 1")[0]
    home()
    helper("remind-task", task=task, seconds=15)
    seen = notice(title, 120)
    must(seen["lockScreen"] == 0 and "reminder" in (seen.get("public") or ""), f"on a locked phone it says {seen.get('public')!r}")
    helper("press", title=title, action="Done")
    wait_for(lambda: rows(f"SELECT done FROM tasks WHERE id = {task}")[0][0], 8, "the task done", every=1)
    return f"it came, a locked phone says only {seen['public']!r}, and Done ticked the task"


@about("310, 312, 854")
def note_reminder_during_an_edit():
    other = note_id("Root canal")
    home()
    text = f"Tin drum {STAMP}"
    mine = new_note(text)
    helper("remind-note", note=other, seconds=20)
    tap(text)
    tap("Edit note")
    write(" half")
    title = wait_for(lambda: next((n["title"] for n in notices() if n["channel"] == "reminders"), None), 120, "the reminder")
    helper("press", title=title)
    expect("Root canal")
    must(text_of(mine) == text + " half", f"the half-edited note was saved as {text_of(mine)!r}")
    return "it came during an edit, opened its own note, and the edit was saved"


# ---- requests: the watcher, with made-up messages only (840-844) ----

def watcher_off():
    """Android's access first, then Trace's own switch, which deletes everything caught."""
    shell(f"cmd notification disallow_listener {LISTENER}", check=False)
    try:
        helper("unwatch")
        print("the watcher is off and empty, its notification access is taken back")
    except (Unexpected, SystemExit) as e:
        print("NOT switched off: the watcher.", e)


def caught():
    """What is waiting; stops everything if it isn't from this PC."""
    found = rows("SELECT packageName, text, status, aiLabel FROM requests", base="inbox")
    if any(p not in ("com.android.shell", "") for p, *_ in found):
        watcher_off()
        sys.exit("STOPPED: a message of another app got into Trace test. It is deleted again; nothing of it is shown here.")
    return found


def post(who, text, tag):
    shell(f"cmd notification post -S messaging --conversation '{who}' --message '{who}:{text}' {tag} x")


def watcher_on():
    """No app allowed before Android gives access: WhatsApp and Messages can't get in, not even for a moment."""
    if helper("watch") != "no app allowed":
        sys.exit("The watcher's app list isn't empty: not giving it access.")
    shell(f"cmd notification allow_listener {LISTENER}")
    time.sleep(2)
    caught()


@about("120, 840")
def only_allowed_apps_are_read():
    watcher_off()
    watcher_on()
    post("Rohit", "kal call karna", "t0")
    time.sleep(3)
    must(not caught(), "a message was kept although no app is allowed")
    home()
    menu("Requests from messages")
    tap("Settings")
    scroll_to("com.android.shell")
    tap("com.android.shell")
    post("Rohit", "kal call karna", "t1")
    wait_for(lambda: len(caught()) == 1, 10, "the message from the allowed app", every=1)
    filter_off()
    return "nothing kept while no app is allowed; after allowing Shell its message is there"


def requests_page():
    home()
    menu("Requests from messages")
    on_top("ReviewActivity")


def button_of(message, button):
    """[button] on the card of [message]: the first one below its text."""
    seen = scroll_to(message, times=4)
    y = find(message, seen)[2]
    below = [n for n in seen if n[0] == button and n[2] > y]
    if not below:
        swipe_up()
        seen = nodes()
        at = find(message, seen)
        below = [n for n in seen if n[0] == button and at and n[2] > at[2]]
    must(below, f"no \"{button}\" under {message!r}")
    return min(below, key=lambda n: n[2])


def press_button(message, button):
    at = button_of(message, button)
    tap(button, seen=[at])


def filter_off():
    """An earlier `evening` leaves the AI filter on; then the requests have other lines and other rules."""
    requests_page()
    if find("Turn on"):
        return
    tap("Settings")
    on_top("WatcherSettingsActivity")
    tap("AI filter (Gemma)", seen=scroll_to("AI filter (Gemma)"))
    time.sleep(1)
    requests_page()
    must(find("Turn on"), "the AI filter from an earlier run couldn't be switched off")


@about("843")
def three_buttons_on_one_line():
    requests_page()
    button_of("kal call karna", "Not for me")  # scrolls there; then all three from one look, because the page may still move
    seen = nodes()
    y = find("kal call karna", seen)[2]
    heights = [min(n[2] for n in seen if n[0] == b and n[2] > y) for b in ("Make task", "Done", "Not for me")]
    must(max(heights) - min(heights) < 25, f"they are at the heights {heights}")
    return "at the phone's own font size"


@about("843")
def not_for_me_without_the_filter():
    requests_page()
    press_button("kal call karna", "Not for me")
    expect("Not for you:")
    # The line shows at once, the words go a moment later.
    wait_for(lambda: not any(t == "kal call karna" for _, t, *_ in caught()), 6, "its words to leave the database", every=1)
    tap("Undo")
    wait_for(lambda: any(t == "kal call karna" for _, t, *_ in caught()), 6, "the message back", every=1)
    return "gone with its words, and Undo brought both back"


@about("841, 842, 843")
def make_task_with_its_day():
    import datetime
    last = rows("SELECT IFNULL(MAX(id), 0) FROM tasks")[0][0]  # a run that failed half-way leaves its task behind
    day = lambda: (rows(f"SELECT dueDay FROM tasks WHERE id > {last} AND title LIKE '%call karna%'") or [("no task",)])[0][0]
    today = datetime.date.today()
    requests_page()
    press_button("kal call karna", "Make task")
    seen = expect("Task made", "Tomorrow", "Pick day")
    night = datetime.datetime.now().hour < 5  # then "kal" means the day that has just begun (decision 561)
    kal = today if night else today + datetime.timedelta(days=1)
    must(day() == str(kal), f"\"kal\" gave the day {day()}, not {kal}")
    if not night:
        tap("Today", seen=seen)
        wait_for(lambda: day() == str(today), 6, "the day changed to today", every=1)
    tap("Undo")
    wait_for(lambda: day() == "no task", 6, "the task gone again", every=1)
    must(any(t == "kal call karna" for _, t, *_ in caught()), "Undo didn't bring the request back")
    return f"made for {kal}{'' if night else ', moved to today'}, Undo took the task away and brought the request back"


@about("843")
def two_handled_undo_the_first():
    post("Neha", "please send me the photos", "t2")
    wait_for(lambda: len(caught()) >= 2, 10, "the second message", every=1)
    requests_page()
    press_button("kal call karna", "Done")
    press_button("please send me the photos", "Not for me")
    seen = expect("Done: kal call karna", "Not for you:")
    line = find("Done: kal call karna", seen)
    undo = min((n for n in seen if n[0] == "Undo"), key=lambda n: abs(n[2] - line[2]))
    tap("Undo", seen=[undo])
    wait_for(lambda: any(t == "kal call karna" for _, t, *_ in caught()), 6, "the first request back", every=1)
    return "both lines stayed; the first one could still be undone last"


@about("688")
def filter_turned_on():
    requests_page()
    tap("Turn on")
    expect("Let Gemma sort your messages?")
    asked_for = [n for n in nodes() if n[0] == "Turn on"]
    tap("Turn on", seen=[max(asked_for, key=lambda n: n[2])])
    time.sleep(1)
    post("Aman group", "nice photo", "t3")
    wait_for(lambda: any(t == "nice photo" for _, t, *_ in caught()), 10, "chatter kept for the filter", every=1)
    return "switched on in the list; it now keeps chatter for Gemma too"


def evening(level, messages):
    """The evening reminder in 3 minutes, on battery at [level] %; (the reminder, how late, what the log says)."""
    if any(n["channel"] == "evening_review" for n in notices()):
        home()  # closing Trace by force takes an earlier one away
    since = shell("date '+%m-%d %H:%M:%S.000'").strip()
    for i, (who, text) in enumerate(messages):
        post(who, text, f"e{level}-{i}")
    shell("dumpsys battery unplug")
    shell(f"dumpsys battery set level {level}")
    try:
        home()
        due = helper("review-in", minutes=3)
        act("input keyevent HOME")
        hour, minute = map(int, due.split(":")[:2])
        # Android may move the job by some minutes, and sorting itself may take 4.
        seen = wait_for(lambda: next((n for n in notices() if n["channel"] == "evening_review"), None), 900, "the evening reminder", every=5)
        now = time.localtime()
        late = (now.tm_hour * 60 + now.tm_min) - (hour * 60 + minute)
    finally:
        shell("dumpsys battery reset", check=False)
    log = shell(f"logcat -d -s TraceWatcher:I -T '{since}'")
    sorted_as = re.findall(r"Before the reminder: (\w+)", log)
    return seen, f"{late} min after its time", (sorted_as or ["nothing"])[-1]


@about("840")
def sorted_before_the_reminder():
    seen, late, log = evening(60, [("Rohit", "bring the drill on sunday"), ("Neha", "send me the photos"), ("Karan", "good morning"),
                                   ("Priya", "kal 5 baje doctor ke paas jaana"), ("Sahil", "haha nice one")])
    must("request" in (seen["title"] or "") and "not sorted" not in (seen["text"] or ""), f"it says {seen['title']!r}, {seen['text']!r}; log {log}")
    must(log == "SORTED", f"the log says {log}")
    return f"{seen['title']!r}, everything sorted, {late}"


@about("840")
def reminds_without_sorting_while_trace_is_busy():
    """Below 30 % it doesn't sort either, but the app asks the battery itself, which adb can't fake: a PC test covers that."""
    try:
        home()
        helper("speech", timeout=120, seconds=1500, **{"as": "import"})
        wait_for(percent, 90, "a transcription to be busy with", every=1)
        seen, late, log = evening(60, [("Rohit", "call the plumber please"), ("Neha", "are you coming tomorrow")])
    finally:
        shell(f"am force-stop {PACKAGE}", check=False)
        forget_speech()
    must(log == "BUSY", f"the log says {log}; the reminder {seen['title']!r}, {seen['text']!r}")
    must("not sorted yet" in (seen["title"] or "") + (seen["text"] or ""), f"it says {seen['title']!r}, {seen['text']!r}")
    return f"{seen['title']!r}, {seen['text']!r}, {late}"


# ---- features: older ones that were only waiting for somebody to try them ----

@about("665, 678, 679")
def make_a_checklist():
    home()
    note = new_note(f"Task for tomorrow * get external drive * call bank {STAMP}")
    open_note(note)
    expect("a list of 2 tasks")
    tap("Make checklist")
    seen = expect("Undo")
    must(text_of(note).count("[ ] ") == 2, f"the note is now {text_of(note)!r}")
    tap("Undo", seen=seen)
    expect("a list of 2 tasks")
    time.sleep(3)
    must("[ ]" not in text_of(note), "Undo put the line back on screen, but 3 s later the checklist is still what's saved")
    return "two boxes, and Undo put the line back"


@about("660, 679")
def add_a_task():
    home()
    tap("Tasks")
    tap("Add a task")
    write(f"Buy rope {STAMP}")
    tap("Tomorrow")
    tap("Add task")
    due = wait_for(lambda: rows(f"SELECT dueDay FROM tasks WHERE title = 'Buy rope {STAMP}'"), 6, "the task", every=1)[0][0]
    must(due, "it has no day")
    return f"saved for {due}"


@about("663, 679")
def ticking_a_task_ticks_its_box():
    home()
    job = f"wash car {STAMP}"
    note = new_note(f"Task for sunday * {job} * oil gate {STAMP}")
    open_note(note)
    tap("Make checklist")
    wait_for(lambda: f"[ ] {job}" in text_of(note), 6, "the boxes", every=1)
    home()
    tap("Tasks")
    line = next(n for n in scroll_to(job) if n[0] == job)
    button = min((n for n in nodes() if n[0] == "Make task"), key=lambda n: abs(n[2] - line[2]))
    must(abs(button[2] - line[2]) < 80, "no \"Make task\" beside the line")
    tap("Make task", seen=[button])
    wait_for(lambda: rows(f"SELECT 1 FROM tasks WHERE title = '{job}' AND done = 0"), 6, "the task", every=1)
    home()
    tap("Tasks")
    row = next(n for n in scroll_to(job) if n[0] == job)
    press_at(int(screen_size()[0] * .11), row[2])  # its box, left of the words; it has no name of its own
    wait_for(lambda: rows(f"SELECT 1 FROM tasks WHERE title = '{job}' AND done = 1"), 6, "the task done", every=1)
    wait_for(lambda: f"[x] {job}" in text_of(note), 6, "the box in the note ticked", every=1)
    must(f"[ ] oil gate {STAMP}" in text_of(note), "the other box was ticked too")
    return "a task made from a note's line: ticked in Tasks, its box in the note is ticked, the other isn't"


@about("664")
def making_tasks_twice_from_a_list():
    home()
    job, other = f"10.30 am dentist {STAMP}", f"collect parcel {STAMP}"
    note = new_note(f"Task for sunday * {job} * {other}")
    open_note(note)
    tap("Make checklist")
    wait_for(lambda: f"[ ] {job}" in text_of(note), 6, "the boxes", every=1)
    made = lambda: sorted(t for t, in rows(f"SELECT title FROM tasks WHERE noteId = {note}"))
    for _ in range(2):  # an open box starts ticked in the dialog, also when it has its task already
        tap("More options")
        tap("Make tasks…")
        tap(f"Make {len([job, other])} tasks")
        wait_for(lambda: len(made()) >= 2, 6, "the tasks", every=1)
        time.sleep(2)
    must(made() == [job, other], f"the note's tasks are now {made()}")
    return f"{job!r} kept its time in the title; the second time made nothing double"


@about("620, 629")
def own_title():
    home()
    text = f"Plain words {STAMP}"
    note = new_note(text)
    open_note(note)
    tap("Edit note")
    tap("Title")
    write(f"Goa plan {STAMP}")
    time.sleep(2.5)
    home()
    expect(f"Goa plan {STAMP}")
    return "typed, saved, shown on Home"


@about("641, 646")
def select_in_the_search():
    search("riya")
    hide_keyboard()
    seen = nodes()
    names = titles()
    cards = [n for n in seen if n[0] in names and n[2] < .8 * screen_size()[1]]
    must(len({n[0] for n in cards}) >= 2, "fewer than two results with a title on screen")
    first, second = cards[0], next(n for n in cards if n[0] != cards[0][0])
    tap(first[0], hold=True, seen=[first])
    seen = expect("1 selected")
    tap(second[0], seen=seen)
    expect("2 selected", "Delete", "More actions")
    back()
    seen = nodes()
    ticks, open_search = find("2 selected", seen), find("Clear search", seen)
    must(not ticks and open_search, f"Back {'kept' if ticks else 'cleared'} the ticks and {'kept' if open_search else 'closed'} the search")
    return "two ticked, the bar shows; Back clears the ticks and keeps the search"


@about("600, 607")
def timeline_filter():
    home()
    menu("Timeline")
    tap("Type")
    tap("Conversations")
    if not find("Clear"):
        back()
    seen = expect("Clear")
    must(any(n[0].startswith("Conversation ") for n in seen), "no conversation is there")
    must(not find("Grocery list", seen), "a typed note is still there")
    tap("Clear", seen=seen)
    return "only conversations, and Clear brings the rest back"


def no_more_widgets():
    shell(f"appwidget revokebind --package {PACKAGE} --user 0", check=False)


SET_UP = {"requests": [only_allowed_apps_are_read], "evening": [only_allowed_apps_are_read, filter_turned_on]}
CLEAN_UP = {"requests": watcher_off, "evening": watcher_off, "widgets": no_more_widgets}
GROUPS = {
    "first": [transcript_arrives, percentage_climbs, notice_opens_the_conversation],
    "search": [typing_survives_a_forced_close, far_line_of_a_conversation, far_line_of_a_note, results_keep_their_place,
               words_in_an_image, find_in_a_conversation, searched_note_stays_open, found_task_opens_tasks],
    "back": [from_tasks, from_the_timeline, from_a_person, from_a_related_note, bin_from_tasks, turning_the_phone, turning_a_conversation, turning_with_an_open_task_dialog,
             screenshots_are_black, opened_from_outside, app_lock_and_back_to_the_same_screen, note_from_the_lock_screen],
    "ask": [source_opens_at_its_line, answer_goes_on_behind_a_source, bin_from_ask, leaving_mid_answer_then_summarizing, turning_while_it_answers,
            emoji_note, rating_an_answer, tasks_from_ask],
    "chat": [chat_follows_up, stop_in_the_chat],
    "photo": [low_memory_after_an_answer, closed_behind_the_picker, hindi_bill, price_on_a_tilted_bill],
    "record": [microphone_refused, voice_note, one_minute_during_a_transcription, redo_summary_keeps_the_old_one],
    "record-long": [six_minutes_during_a_transcription],
    "resume": [goes_on_after_a_forced_close],
    "resume-end": [and_ends_complete],
    "background": [summary_while_closed],
    "fixes": [fix_reaches_a_voice_note],
    "correct": [line_by_line, half_a_word_survives, plays_by_itself_and_transcribed_again, roman_is_remembered, deleted_on_its_page_and_undone],
    "settings": [settings_pages, a_kind_of_notification, lock_over_settings, reminder_on_a_card_changed_and_removed, turning_with_remind_me_open],
    "turning": [turning_while_finding, turning_keeps_undo_after_a_merge, turning_after_an_undone_delete, a_tasks_note_is_reachable_sideways, a_long_list_keeps_its_place],
    "images": [text_in_an_attached_image, text_in_a_screenshot, ten_images_on_one_note],
    "widgets": [tasks_widget, note_widget],
    "reminders": [task_reminder, note_reminder_during_an_edit],
    "requests": [only_allowed_apps_are_read, three_buttons_on_one_line, not_for_me_without_the_filter, make_task_with_its_day,
                 two_handled_undo_the_first],
    "evening": [only_allowed_apps_are_read, filter_turned_on, sorted_before_the_reminder, reminds_without_sorting_while_trace_is_busy],
    "features": [make_a_checklist, add_a_task, ticking_a_task_ticks_its_box, making_tasks_twice_from_a_list, own_title, select_in_the_search, timeline_filter],
}


def restore(_):
    done = put_back()
    helper("notices")  # any question switches Trace test's app lock and screenshot block off
    return 0 if done else 1


def compare(_):
    rows = [json.loads(line) for line in RESULTS.read_text(encoding="utf-8").splitlines()]
    print(f"{'label':<14}{'runs':>5}{'open ms':>9}  {'home: late %, p50/p90/p95/p99 ms':<36}{'conversation: the same'}")
    for label in dict.fromkeys(r["label"] for r in rows):
        mine = [r for r in rows if r["label"] == label]
        mid = lambda pick: statistics.median(pick(r) for r in mine)
        cell = lambda s: f"{mid(lambda r: r[s]['late_percent']):5.1f} %  " + "/".join(
            f"{mid(lambda r: r[s]['ms'][n]):.0f}" for n in ("50", "90", "95", "99"))
        print(f"{label:<14}{len(mine):>5}{mid(lambda r: r['open_ms']):>9.0f}  {cell('home'):<36}{cell('conversation')}")


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("install")
    p.add_argument("apk", nargs="?")
    p.set_defaults(run=install)
    sub.add_parser("fill").set_defaults(run=fill)
    p = sub.add_parser("measure")
    p.add_argument("label")
    p.set_defaults(run=measure)
    sub.add_parser("top-up").set_defaults(run=top_up)
    sub.add_parser("compare").set_defaults(run=compare)
    sub.add_parser("check").set_defaults(run=check)
    sub.add_parser("models").set_defaults(run=models)
    sub.add_parser("try-models").set_defaults(run=try_models)
    sub.add_parser("restore").set_defaults(run=restore)
    for name, steps in GROUPS.items():
        p = sub.add_parser(name)
        p.add_argument("checks", nargs="*", metavar="check", help=", ".join(step.__name__ for step in steps))
        p.add_argument("--sound", action="store_true", help="play a Hindi sentence on the PC during recordings")
        p.set_defaults(run=functools.partial(run_group, name))
    args = parser.parse_args()
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(args.run(args) or 0)


if __name__ == "__main__":
    main()
