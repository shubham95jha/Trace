"""python -m unittest discover -s scripts/capture-test"""
import json
import unittest
from pathlib import Path

import build
import score
from distractors import distractors

HERE = Path(__file__).resolve().parent


class ScoreTest(unittest.TestCase):
    def test_dates_and_numbers_fold(self):
        self.assertTrue(score.fact_found("26 dec", "Your appointment is on December 26th at 4:30 pm"))
        self.assertTrue(score.fact_found("26 dec", "Friday, 26th December"))
        self.assertTrue(score.fact_found("6850", "It cost Rs 6,850."))
        self.assertTrue(score.fact_found("24990", "₹24,990.00"))
        self.assertFalse(score.fact_found("15 feb", "15 March"))

    def test_grades(self):
        self.assertEqual(score.grade(["telma", "subah|morning"], "Telma 40 in the morning"), "right")
        self.assertEqual(score.grade(["telma", "subah|morning"], "Telma 40"), "partly")
        self.assertEqual(score.grade(["telma"], "I couldn't find that"), "wrong")
        self.assertEqual(score.grade(["telma"], ""), "wrong")


class SetTest(unittest.TestCase):
    def test_every_question_points_at_real_captures(self):
        captures = json.loads((HERE / "captures.json").read_text(encoding="utf-8"))
        questions = json.loads((HERE / "questions.json").read_text(encoding="utf-8"))
        export, testset, keys = build.build(captures, questions, grow=20)
        self.assertEqual(len(testset["questions"]), len({q["id"] for q in questions["questions"]}))
        self.assertEqual(len(export["notes"]), len(captures["notes"]) + 20)
        # Distractors never land on the days the date and count questions ask about.
        for d in distractors(300):
            self.assertNotIn(d["at"][:10], {"2026-12-18", "2026-12-20", "2026-12-22", "2026-12-23"})
            self.assertIn(d["type"], {"TEXT", "CONVERSATION"})

    def test_multi_image_text_is_numbered_like_the_app(self):
        self.assertEqual(build.combined_text(["a", "b"]), "Image 1: a\n\nImage 2: b")
        self.assertEqual(build.combined_text(["only"]), "only")


if __name__ == "__main__":
    unittest.main()
