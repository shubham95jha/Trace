"""Unit tests for when.py, the rules that read dates and times from a command (decision 494)."""
import json
import os
import unittest
from datetime import datetime

from when import normalize, resolve

HERE = os.path.dirname(os.path.abspath(__file__))
NOW = datetime.fromisoformat("2026-12-15T22:00:00+05:30")  # a Tuesday


class WhenRules(unittest.TestCase):
    def test_held_out_phrases(self):
        cases = json.load(open(os.path.join(HERE, "when-heldout.json"), encoding="utf-8"))
        now = datetime.fromisoformat(cases["now"])
        for c in cases["cases"]:
            got = resolve(c["text"], now, past=c.get("past", False))
            for field, value in c["expect"].items():
                self.assertEqual(got.get(field), value, f"{c['id']} {c['text']!r}: {got}")
            if "repeat" not in c["expect"]:
                self.assertIn(got.get("repeat"), (None, "none"), c["id"])

    def test_the_command_set(self):
        path = os.path.join(HERE, "..", "..", "tools", "summary-bench", "assistant-cases", "commands.json")
        cases = json.load(open(path, encoding="utf-8"))
        from score_assistant import DATE_FIELDS, check_field
        for c in cases["cases"]:
            fields = {f: r for f, r in c["expect"]["fields"].items() if f in DATE_FIELDS | {"repeat"}}
            if not any(f in DATE_FIELDS for f in fields):
                continue
            got = resolve(c["text"], NOW, past=c["expect"]["action"] in ("search_notes", "delete_notes", "tag_notes"))
            for f, rule in fields.items():
                self.assertTrue(check_field(f, rule, got.get(f)), f"{c['id']}: {f} = {got.get(f)}")

    def test_devanagari_digits_and_words(self):
        self.assertEqual(normalize("कल ९ बजे"), "kal 9 baje")
        self.assertEqual(resolve("कल सुबह ९ बजे", NOW), {"date": "2026-12-16", "time": "09:00", "repeat": "none"})

    def test_bare_hour_means_the_likely_half_of_the_day(self):
        self.assertEqual(resolve("kal 4 baje", NOW)["time"], "16:00")
        self.assertEqual(resolve("kal 8 baje", NOW)["time"], "08:00")
        self.assertEqual(resolve("kal raat 9 baje", NOW)["time"], "21:00")

    def test_a_time_already_past_today_goes_to_tomorrow(self):
        self.assertEqual(resolve("remind me at 9 am", NOW)["date"], "2026-12-16")
        self.assertEqual(resolve("remind me at 11 pm", NOW)["date"], "2026-12-15")

    def test_nothing_said_gives_nothing(self):
        self.assertEqual(resolve("add eggs to the shopping list", NOW), {})


if __name__ == "__main__":
    unittest.main()
