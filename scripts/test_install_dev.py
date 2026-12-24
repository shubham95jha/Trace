"""The install script's rules, without a phone: python -m unittest scripts/test_install_dev.py"""
import importlib.util
import sqlite3
import tempfile
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("install_dev", Path(__file__).with_name("install-dev.py"))
dev = importlib.util.module_from_spec(spec)
spec.loader.exec_module(dev)
TODAY = "2026-12-25"


class Rules(unittest.TestCase):
    def why(self, package=dev.PACKAGE, code=1502, phone=1502, day="2026-12-24", again=False):
        return dev.refusal(package, code, phone, day, TODAY, again)

    def test_a_newer_or_equal_build_of_trace_dev_is_fine(self):
        self.assertIsNone(self.why())
        self.assertIsNone(self.why(code=1602))
        self.assertIsNone(self.why(phone=1))

    def test_never_the_real_trace_or_the_test_app(self):
        self.assertIn("not Trace dev", self.why(package="app.trace.android"))
        self.assertIn("not Trace dev", self.why(package="app.trace.android.trial"))
        self.assertIn("not Trace dev", self.why(package=None))

    def test_never_an_older_build(self):
        self.assertIn("older", self.why(code=1502, phone=1602))

    def test_once_a_day_unless_asked(self):
        self.assertIn("today", self.why(day=TODAY))
        self.assertIsNone(self.why(day=TODAY, again=True))

    def test_not_a_phone_without_trace_dev(self):
        self.assertIn("right phone", self.why(phone=None))

    def test_what_android_says_is_read_right(self):
        self.assertEqual((dev.PACKAGE, 1502), dev.badging(f"package: name='{dev.PACKAGE}' versionCode='1502' versionName='x'"))
        self.assertEqual((1502, "2026-12-24"), dev.installed("  versionCode=1502 minSdk=33\n  lastUpdateTime=2026-12-24 21:36:01"))
        self.assertEqual((None, None), dev.installed("Unable to find package"))

    def test_a_call_or_a_recording_stops_it(self):
        self.assertIsNone(dev.busy("mCallState=0\n mCallState=0", "isForeground=false"))
        self.assertIn("call", dev.busy("mCallState=0\n mCallState=2", ""))
        self.assertIn("call", dev.busy("", ""))
        self.assertIn("recording", dev.busy("mCallState=0", "isForeground=true foregroundId=2"))

    def test_the_copy_is_checked_and_counted(self):
        with tempfile.TemporaryDirectory() as folder:
            db = Path(folder) / "trace.db"
            con = sqlite3.connect(db)
            for table in ("notes", "conversation_segments", "correction_events", "tasks"):
                con.execute(f"CREATE TABLE {table} (id INTEGER)")
            con.execute("INSERT INTO notes VALUES (1), (2)")
            con.commit()
            con.close()
            before = dev.count(folder)
            self.assertEqual(2, before["notes"])
            self.assertEqual(["notes: 2 before, 1 now"], dev.losses(before, dict(before, notes=1)))
            self.assertEqual([], dev.losses(before, dict(before, notes=3)))
            db.write_bytes(b"not a database" * 400)
            with self.assertRaises(sqlite3.Error):
                dev.count(folder)


if __name__ == "__main__":
    unittest.main()
