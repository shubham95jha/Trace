import json
import unittest

from feedback_to_testset import latest, merge


def line(id, time, rating, question="aaj kya karna hai?", right=None, screen="ASK", read=(139, 129), cited=(139,)):
    e = {"id": id, "time": time, "screen": screen, "question": question, "answer": "• hang clothes [1]",
         "cited": list(cited), "read": list(read), "path": "tasks", "rating": rating, "app": "v"}
    if right is not None:
        e["rightAnswer"] = right
    return json.dumps(e, ensure_ascii=False)


class FeedbackToTestsetTest(unittest.TestCase):
    def test_newest_rating_counts_and_taken_back_is_dropped(self):
        lines = [line("a", 1, "UP"), line("a", 3, "DOWN", right="x"), line("b", 2, "DOWN"), line("b", 5, "NONE"),
                 "{broken", line("a", 1, "UP")]  # an older copy pulled again later
        self.assertEqual([("a", "DOWN")], [(e["id"], e["rating"]) for e in latest(lines)])

    def test_thumbs_down_with_answer_becomes_a_question_once(self):
        ratings = latest([
            line("a", 1766379600000, "DOWN", right="hang clothes, draft a convo"),
            line("b", 2, "DOWN"),  # no right answer: skipped
            line("c", 3, "DOWN", right="x", screen="CHAT"),  # chat: not about notes
            line("d", 4, "UP", question="pending tasks"),
        ])
        testset = {"questions": [{"id": "q01", "question": "When is the mandap?"}]}
        self.assertEqual(1, merge(testset, ratings))
        q = testset["questions"][-1]
        self.assertEqual("f001", q["id"])
        self.assertEqual("hang clothes, draft a convo", q["answer"])
        self.assertEqual([139, 129], q["expected_notes"])
        self.assertEqual("2025-12-22T10:30:00+05:30", q["now"])
        self.assertTrue(q["needs_review"])
        # Again: nothing new. With 👍: the kept-right question, numbered on.
        self.assertEqual(0, merge(testset, ratings))
        self.assertEqual(1, merge(testset, ratings, with_up=True))
        self.assertEqual(("f002", "• hang clothes [1]", [139]),
                         (testset["questions"][-1]["id"], testset["questions"][-1]["answer"], testset["questions"][-1]["expected_notes"]))

    def test_same_question_in_other_case_is_skipped(self):
        testset = {"questions": [{"id": "f007", "question": "Aaj  kya karna hai?"}]}
        self.assertEqual(0, merge(testset, latest([line("a", 1, "DOWN", right="x")])))


if __name__ == "__main__":
    unittest.main()
