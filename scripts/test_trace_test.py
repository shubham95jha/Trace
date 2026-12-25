"""The phone script's own logic, without a phone: python -m unittest scripts/test_trace_test.py

Whether the texts it looks for are really on Trace's screens is only half covered here (they have to be in the code);
that they're on the right screen, only the phone can say."""
import contextlib
import importlib.util
import io
import json
import re
import shutil
import struct
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("trace_test", HERE / "trace-test.py")
tt = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tt)
SOURCE = (HERE / "trace-test.py").read_text(encoding="utf-8")
GIT_BASH = Path("C:/Program Files/Git/bin/bash.exe")  # on Windows a plain "bash" can be WSL's
BASH = str(GIT_BASH) if GIT_BASH.exists() else shutil.which("bash")


def quietly(run, *args, **kw):
    """Runs it and returns (its result or the message it stopped with, what it printed)."""
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        try:
            result = run(*args, **kw)
        except SystemExit as e:
            result = e
    return result, out.getvalue()


class FakePhone:
    """Remembers settings and every command."""

    def __init__(self):
        self.settings = {"global stay_on_while_plugged_in": "0", "system screen_off_timeout": "120000",
                         "global heads_up_notifications_enabled": "null", "system accelerometer_rotation": "1",
                         "system user_rotation": "0"}
        self.said, self.crash, self.broken = [], "", False

    def shell(self, command, check=True, timeout=60):
        self.said.append(command)
        if self.broken and command.startswith(("settings put", "settings delete")):
            return ""
        if m := re.fullmatch(r"settings get (\S+ \S+)", command):
            return self.settings.get(m[1], "null") + "\n"
        if m := re.fullmatch(r"settings put (\S+ \S+) (\S+)", command):
            self.settings[m[1]] = m[2]
        if m := re.fullmatch(r"settings delete (\S+ \S+)", command):
            self.settings[m[1]] = "null"
        if command.startswith("logcat -b crash"):
            return self.crash
        if command.startswith("dumpsys package"):
            return "    versionCode=1602 minSdk=33 targetSdk=37\n    lastUpdateTime=2026-12-26 19:02:11\n"
        return ""


class WithPhone(unittest.TestCase):
    def setUp(self):
        self.phone = FakePhone()
        self.own = dict(self.phone.settings)
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        for name, value in {"shell": self.phone.shell, "ready": lambda: None, "watch_for_a_finger": lambda: None, "home": lambda: None,
                            "SETTINGS": self.folder / "settings.json", "FIRST": self.folder / "first.txt"}.items():
            patch = mock.patch.object(tt, name, value)
            patch.start()
            self.addCleanup(patch.stop)


class StopsForAHand(WithPhone):
    def test_a_touch_stops_the_next_tap(self):
        touched = mock.Mock(**{"poll.return_value": 0})
        with mock.patch.object(tt, "FINGER", [touched]), self.assertRaises(SystemExit):
            tt.act("input tap 1 1")
        self.assertEqual([], self.phone.said)


class LeavesThePhoneAsItWas(WithPhone):
    def after(self, step):
        result, said = quietly(tt.group, step)
        self.assertEqual(self.own, self.phone.settings)
        self.assertIn("dumpsys battery reset", self.phone.said)
        self.assertFalse(tt.SETTINGS.exists())
        return result, said

    def test_after_a_good_check(self):
        def fine():
            self.assertEqual("3", self.phone.settings["global stay_on_while_plugged_in"])
            self.assertEqual("0", self.phone.settings["global heads_up_notifications_enabled"])
            return "seen"
        result, said = self.after(fine)
        self.assertEqual(0, result)
        self.assertRegex(said, r"OK +fine: seen")

    def test_after_a_failure_a_mistake_and_a_stop(self):
        def fails():
            raise tt.Unexpected("not on screen: ['Undo']")
        result, said = self.after(fails)
        self.assertEqual(1, result)
        self.assertIn("FAILED fails: not on screen: ['Undo']", said)

        def broken():
            return [][0]
        self.assertIn("the check itself broke: IndexError", self.after(broken)[1])

        def a_call_comes():
            raise SystemExit("A call is on")
        self.assertIsInstance(self.after(a_call_comes)[0], SystemExit)

    def test_a_run_cut_off_before_does_not_become_the_phones_own_settings(self):
        quietly(tt.borrow_settings)  # and then the PC went off
        self.assertNotEqual(self.own, self.phone.settings)
        self.after(lambda: "seen")

    def test_says_when_it_could_not(self):
        quietly(tt.borrow_settings)
        self.phone.broken = True
        result, said = quietly(tt.put_back)
        self.assertFalse(result)
        self.assertIn("NOT put back", said)
        self.assertTrue(tt.SETTINGS.exists())  # so `restore` still knows them

    def test_a_failing_clean_up_does_not_stop_it(self):
        def clean_up():
            raise ValueError
        with self.assertRaises(ValueError):
            quietly(tt.group, lambda: "seen", cleanup=clean_up)
        self.assertEqual(self.own, self.phone.settings)


class Order(WithPhone):
    def run_named(self, name, steps, checks=()):
        with mock.patch.dict(tt.GROUPS, {name: steps}):
            return quietly(tt.run_group, name, mock.Mock(checks=list(checks)))

    def test_nothing_runs_before_first_has_passed_on_this_install(self):
        ran = []
        look = lambda: ran.append(1) or "seen"
        self.assertIsInstance(self.run_named("search", [look])[0], SystemExit)
        tt.FIRST.write_text("versionCode=1502 lastUpdateTime=2026-12-24")
        self.assertIsInstance(self.run_named("search", [look])[0], SystemExit)
        self.assertEqual([], ran)

        def arrives():
            tt.PASSED.add("transcript")
            return "3 minutes"
        self.assertEqual(0, self.run_named("first", [arrives])[0])
        self.assertEqual("versionCode=1602 lastUpdateTime=2026-12-26 19:02:11", tt.FIRST.read_text())
        self.assertEqual(0, self.run_named("search", [look])[0])

    def test_a_crash_in_first_stops_everything(self):
        def arrives():
            tt.PASSED.add("transcript")
            self.phone.crash = f"FATAL EXCEPTION: main\nProcess: {tt.PACKAGE}, PID: 1\n"
            return "3 minutes"
        result, said = self.run_named("first", [arrives])
        self.assertEqual(2, result)
        self.assertIn("STOP", said)
        self.assertFalse(tt.FIRST.exists())

    def test_one_check_can_be_repeated_with_what_it_builds_on(self):
        tt.FIRST.write_text(tt.this_install())
        ran = []

        def step(name):
            def run():
                ran.append(name)
                return "seen"
            run.__name__ = name
            return run
        a, b, c = step("a"), step("b"), step("c")
        with mock.patch.dict(tt.SET_UP, {"evening": [a]}), mock.patch.dict(tt.CLEAN_UP, {"evening": lambda: ran.append("off")}):
            self.assertEqual(0, self.run_named("evening", [a, b, c], ["c"])[0])
        self.assertEqual(["a", "c", "off"], ran)
        self.assertIn("No check", str(self.run_named("evening", [a, b, c], ["x"])[0]))


@unittest.skipUnless(BASH, "needs a Unix shell")
class Guard(unittest.TestCase):
    """The real guard, in a real shell, with a made-up phone."""
    HOME = "topResumedActivity=ActivityRecord{1 u0 app.trace.android.trial/app.trace.android.MainActivity t9}"

    OK = {"calls": "mCallState=0\n  mCallState=0", "lock": "isKeyguardShowing=false", "focus": "app.trace.android.trial/x", "top": HOME}
    IN_THE_WAY = [
        {"calls": "mCallState=0\n  mCallState=1"},  # it rings on the second SIM
        {"calls": "mCallState=2"}, {"calls": ""}, {"lock": "isKeyguardShowing=true"}, {"focus": "NotificationShade"},
        {"top": HOME.replace(".trial/", "/")},  # the real Trace
        {"top": HOME.replace(".trial/", ".debug/")}, {"top": ""},
    ]

    def test_taps_only_when_nothing_is_in_the_way(self):
        with mock.patch.object(tt, "shell", return_value="TRACE-DONE\n") as said:
            tt.act("input tap 1 2")
        command = said.call_args.args[0]
        phone = """dumpsys() { case "$1" in telephony.registry) echo "$calls";; window) echo "$lock"; echo "  mCurrentFocus=Window{1 u0 $focus}";;
            activity) echo "    $top";; esac; }; input() { echo "TAPPED $*"; }\n"""
        # All in one shell: starting one takes seconds on Windows.
        for case in [{}] + self.IN_THE_WAY:
            phone += "".join(f"{k}='{v}'; " for k, v in {**self.OK, **case}.items()) + f"echo CASE; {command}\n"
        out = subprocess.run([BASH, "-c", phone], capture_output=True, text=True, timeout=120).stdout
        answers = [part.split("\n")[1:-1] for part in out.split("CASE")[1:]]
        self.assertEqual([["TAPPED tap 1 2", "TRACE-DONE"]] + [["TRACE-NO"]] * len(self.IN_THE_WAY), answers)

    def test_a_refused_tap_stops_the_run(self):
        with mock.patch.object(tt, "in_front") as why:
            for answer in ("TRACE-NO\n", "", "error: device offline"):
                with mock.patch.object(tt, "shell", return_value=answer), self.assertRaises(SystemExit):
                    tt.act("input tap 1 2")
            self.assertEqual(3, why.call_count)

    def test_every_tap_and_key_goes_through_it(self):
        for number, line in enumerate(SOURCE.splitlines(), 1):
            if re.search(r"""["']input |am start -n""", line) and "def " not in line:
                self.assertRegex(line, r"act\(|up = f|down = f|\bout = shell\(f\"am start -W", f"line {number}")

    def test_never_power_and_never_another_app(self):
        self.assertNotRegex(SOURCE, r"(?i)keycode_power|keyevent (26|power)|connectedAndroidTest")
        self.assertNotRegex(SOURCE, r"app\.trace\.android\.debug|adb uninstall|/data/local/tmp")


class Reading(unittest.TestCase):
    DUMP = ("UI hierarchy dumped to: /dev/tty\n<?xml version='1.0'?><hierarchy>"
            f"<node text='' content-desc='Search notes' package='{tt.PACKAGE}' bounds='[900,100][1000,200]'/>"
            f"<node text='Ask anything…' content-desc='' package='{tt.PACKAGE}' bounds='[0,300][1000,400]'/>"
            f"<node text='Ask' content-desc='' package='{tt.PACKAGE}' bounds='[0,500][100,600]'/>"
            "<node text='Mummy: khana kha liya?' content-desc='' package='com.whatsapp' bounds='[0,0][1000,90]'/></hierarchy>")

    def test_only_trace_tests_own_words(self):
        seen = tt.words_in(self.DUMP)
        self.assertEqual([("Search notes", 950, 150), ("Ask anything…", 500, 350), ("Ask", 50, 550)], seen)
        self.assertEqual("Ask", tt.find("Ask", seen)[0])  # the exact one first
        self.assertEqual("Ask anything…", tt.find("ask any", seen)[0])
        self.assertIsNone(tt.words_in("ERROR: could not get idle state."))

    def test_asks_the_app_itself_when_nothing_stands_still(self):
        never = mock.Mock(stdout=b"ERROR: could not get idle state.")
        with mock.patch.object(tt.devfiles, "run", return_value=never), \
                mock.patch.object(tt, "helper", return_value='[["Stop and save",0,100,200,300]]'):
            self.assertEqual([("Stop and save", 100, 200)], tt.nodes())

    def test_the_helpers_answer(self):
        self.assertEqual('[{"title":"a \\"b\\""}]', tt.answer_of('Broadcast completed: result=-1, data="ok [{"title":"a \\"b\\""}]"\n'))
        for bad in ('Broadcast completed: result=0, data="failed: no note"', "Broadcast completed: result=0"):
            with self.assertRaises(tt.Unexpected):
                tt.answer_of(bad)

    def test_the_percentage(self):
        self.assertEqual(47, tt.percent_in([{"text": None}, {"title": "Trace", "text": "Transcribing conversation… 47%"}]))
        self.assertIsNone(tt.percent_in([{"text": "Loading the speech models…"}]))

    def test_the_same_place(self):
        before = [("a", 1, 100), ("b", 1, 300), ("c", 1, 500), ("d", 1, 700)]
        self.assertTrue(tt.same_place(before, before[:3] + [("new", 1, 700)]))
        self.assertFalse(tt.same_place(before, [(label, x, y + 200) for label, x, y in before]))
        self.assertFalse(tt.same_place([], []))

    def test_a_black_picture(self):
        head = struct.pack("<4I", 100, 200, 1, 1)
        self.assertTrue(tt.picture_is_black(head + b"\0\0\0\xff" * 20000))
        self.assertTrue(tt.picture_is_black(b""))
        self.assertFalse(tt.picture_is_black(head + b"\xf0\xf0\xf0\xff" * 20000))

    def test_types_only_harmless_letters(self):
        with mock.patch.object(tt, "act") as act:
            tt.write("task * call bank")
            act.assert_called_once_with("input text 'task%s*%scall%sbank'")
            for bad in ("it's", "a; rm -r x", "$(reboot)", "नमस्ते"):
                with self.assertRaises(ValueError):
                    tt.write(bad)


class NoRealMessage(unittest.TestCase):
    def test_no_access_before_every_app_is_off(self):
        order = []
        with mock.patch.object(tt, "helper", side_effect=lambda what: order.append(what) or "no app allowed"), \
                mock.patch.object(tt, "shell", side_effect=lambda c: order.append(c)), mock.patch.object(tt, "caught"), \
                mock.patch.object(tt.time, "sleep"):
            tt.watcher_on()
        self.assertEqual("watch", order[0])
        self.assertIn("allow_listener", order[1])
        with mock.patch.object(tt, "helper", return_value="com.whatsapp"), mock.patch.object(tt, "shell") as shell:
            self.assertIsInstance(quietly(tt.watcher_on)[0], SystemExit)
            shell.assert_not_called()

    def test_another_apps_message_stops_it_and_is_not_shown(self):
        found = [("com.android.shell", "kal call karna", "PENDING", None), ("com.whatsapp", "khana kha liya", "PENDING", None)]
        with mock.patch.object(tt, "rows", return_value=found), mock.patch.object(tt, "watcher_off") as off:
            result, said = quietly(tt.caught)
        off.assert_called_once()
        self.assertIsInstance(result, SystemExit)
        self.assertNotIn("khana", said + str(result))


class Checks(unittest.TestCase):
    """Every check is described, and every word it looks for is somewhere in the app."""
    CODE = "\n".join(p.read_text(encoding="utf-8") for folder in ("app/src/main", "app/src/trial") for p in (tt.REPO / folder).rglob("*")
                     if p.suffix in (".kt", ".xml")) + (tt.REPO / "scripts/capture-test/captures.json").read_text(encoding="utf-8")

    def test_names_and_decisions(self):
        steps = [s for g in tt.GROUPS.values() for s in g]
        self.assertEqual([], [s.__name__ for s in steps if not hasattr(s, "decisions")])
        for name, first in tt.SET_UP.items():
            self.assertEqual(first, tt.GROUPS[name][:len(first)])
        defined = set(re.findall(r'@about\([^)]*\)\ndef (\w+)', SOURCE))
        self.assertEqual(defined, {s.__name__ for s in steps})  # none forgotten

    def test_the_words_are_in_the_code(self):
        made = {"Done: kal call karna", "please send me the photos", "KETTLE", "PLATFORM 9",  # from the checks' own notes and messages
                "a list of 2 tasks", "com.android.shell"}  # with a number in it; Android's
        calls = re.findall(r'(?<!def )\b(?:tap|expect|menu|scroll_to|press_button)\(([^\n]*)', SOURCE[SOURCE.index("# ---- first:"):])
        words = {w for call in calls for w in re.findall(r'(?<![f=\w])"([A-Za-z][^"{}\\]*)"', call)} - made
        self.assertGreater(len(words), 60)
        missing = [w for w in sorted(words) if w.lower() not in self.CODE.lower()]
        self.assertEqual([], missing)

    def test_the_made_up_words_match_the_apps(self):
        notes = (tt.REPO / "app/src/trial/kotlin/app/trace/android/trial/TrialNotes.kt").read_text(encoding="utf-8")
        for word in (tt.FAR_TALK, tt.FAR_NOTE, tt.SHELF, tt.LONG, "order brass hooks"):
            self.assertIn(word, notes)
        for name in ("OPEN_NOTE", "NEW_NOTE"):
            self.assertIn(f'"{getattr(tt, name)}"', self.CODE)
        asked = set(re.findall(r'helper\("([a-z-]+)"', SOURCE))
        doors = (tt.REPO / "app/src/trial/kotlin/app/trace/android/trial/TrialNotesReceiver.kt").read_text(encoding="utf-8")
        self.assertEqual(set(), {a for a in asked if f'"{a}" ->' not in doors})


if __name__ == "__main__":
    unittest.main()
