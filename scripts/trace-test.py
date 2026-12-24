#!/usr/bin/env python3
"""Installs, fills and measures "Trace test", the app new versions are tried in (decision 826). Made-up notes only.

    python scripts/trace-test.py install [<apk>]   install or upgrade it (default: the APK `:app:assembleTrial` made)
    python scripts/trace-test.py fill              empty it and fill it with the made-up notes; prints the long note's id
    python scripts/trace-test.py measure <label>   speed of the main screens, one JSON line in build/trace-test-speed.jsonl
    python scripts/trace-test.py compare           the measured labels side by side
    python scripts/trace-test.py check             walk through the screens and say what's wrong; writes one made-up note

It can only touch Trace test (app.trace.android.trial): the package name is fixed below, and never Trace dev or the real
Trace. Before every tap or swipe it checks that no call is on and that Trace test is the app in front; otherwise it stops.

`measure` takes about a minute:
- open: a cold start, the time until the first picture (Android's own "TotalTime"), median of 8;
- home, conversation: Android's frame counts while scrolling (`dumpsys gfxinfo`): how long a frame took and how many
  came late. The conversation has 345 lines, like the longest real one.
Standard library only.
"""
import argparse
import json
import re
import statistics
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import devfiles  # noqa: E402  (scripts/devfiles.py)

PACKAGE = "app.trace.android.trial"
MAIN = f"{PACKAGE}/app.trace.android.MainActivity"
FILLER = f"{PACKAGE}/app.trace.android.trial.TrialNotesReceiver"
LONG = "A long evening at home"  # its title in TrialNotes.kt
REPO = Path(__file__).resolve().parent.parent
APK = REPO / "app/build/outputs/apk/trial/app-trial.apk"
RESULTS = REPO / "build/trace-test-speed.jsonl"
STATE = REPO / "build/trace-test-note.txt"
STARTS = 8


def adb(*args, timeout=60, check=True):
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
        in_front()
        up = f"input swipe {w // 2} {int(h * .75)} {w // 2} {int(h * .35)} 120"
        down = f"input swipe {w // 2} {int(h * .35)} {w // 2} {int(h * .75)} 120"
        shell("; sleep 0.5; ".join([up] * 4 + [down] * 4))
    time.sleep(0.7)
    return frames()


def measure(args):
    if not STATE.exists():
        sys.exit("Fill it first: python scripts/trace-test.py fill")
    ready()
    thermal = cool()
    size = tuple(int(x) for x in re.findall(r"(\d+)x(\d+)", shell("wm size"))[-1])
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
    """From a fresh Home, by tapping its card (it's the newest note)."""
    home()
    tap(LONG)
    for _ in range(10):
        if "ConversationActivity" in shell("dumpsys activity activities | grep topResumedActivity"):
            time.sleep(1.5)
            return
        time.sleep(0.5)
    raise Unexpected("the long conversation didn't open")


# ---- check: walks through the screens like a person would ----

def nodes():
    """Everything on screen: [(text or description, centre x, centre y)], top to bottom."""
    import xml.etree.ElementTree as ET
    for _ in range(3):
        raw = devfiles.run("exec-out", "uiautomator", "dump", "/dev/tty", timeout=60).stdout.decode("utf-8", errors="replace")
        if "<hierarchy" in raw:
            tree = ET.fromstring(raw[raw.index("<hierarchy"):raw.rindex("</hierarchy>") + len("</hierarchy>")])
            found = []
            for n in tree.iter("node"):
                x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]")))
                for label in {n.get("text"), n.get("content-desc")} - {None, ""}:
                    found.append((label, (x1 + x2) // 2, (y1 + y2) // 2))
            return found
        time.sleep(1)  # something was still moving
    raise Unexpected("the screen never stood still")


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


def tap(label, hold=False, seen=None):
    """Presses [label]. [seen] = what a call just before found on screen: reading the screen again takes 2-3 seconds."""
    at = find(label, seen or []) or find(label, expect(label))
    in_front()
    shell(f"input swipe {at[1]} {at[2]} {at[1]} {at[2]} 800" if hold else f"input tap {at[1]} {at[2]}")
    time.sleep(0.6)


def write(text):
    in_front()
    shell("input text " + text.replace(" ", "%s"))
    time.sleep(0.4)


def back():
    in_front()
    shell("input keyevent BACK")
    time.sleep(0.6)


def home():
    shell(f"am force-stop {PACKAGE}")
    shell(f"am start -W -n {MAIN}")
    expect("More options")


def menu_screens():
    """Every ⋮ item that only opens a screen or a window. The ones that open Android's file picker are left out."""
    home_page = expect("More options")
    tap("More options", seen=home_page)
    menu = nodes()
    done = []
    for item in ("Timeline", "Models", "My fixes", "Requests to review", "Colours", "Answer ratings", "Chat with Gemma"):
        if done:
            tap("More options", seen=home_page)
        tap(item, seen=menu)
        page = expect(item.split(" ")[0])
        if len(page) < 2:
            raise Unexpected(f"{item} opened an empty page")
        back()
        done.append(item)
    return ", ".join(done)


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
    ready()
    since = shell("date '+%m-%d %H:%M:%S.000'").strip()
    bad = 0
    home()
    for step in (menu_screens, people_and_tasks, write_undo_redo, find_it, delete_with_undo, long_conversation):
        began = time.time()
        try:
            said = step()
            print(f"ok    {step.__name__}: {said} ({time.time() - began:.0f} s)", flush=True)
        except Unexpected as e:
            bad += 1
            print(f"WRONG {step.__name__}: {e}", flush=True)
            home()  # the next step starts clean
    crash = shell(f"logcat -b crash -d -T '{since}'")
    if PACKAGE in crash:
        bad += 1
        print("CRASHED:", " | ".join(crash.splitlines()[:8]))
    shell(f"am force-stop {PACKAGE}")
    print("all fine" if not bad else f"{bad} things to look at")
    return 1 if bad else 0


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
    sub.add_parser("compare").set_defaults(run=compare)
    sub.add_parser("check").set_defaults(run=check)
    args = parser.parse_args()
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    sys.exit(args.run(args) or 0)


if __name__ == "__main__":
    main()
