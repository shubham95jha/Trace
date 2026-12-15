"""Tests for score_assistant.py and export_db.py. Run: python -m unittest discover -s scripts/ask-lab"""
import base64
import json
import sqlite3
import struct
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import export_db  # noqa: E402
import score_assistant as s  # noqa: E402

REMINDER = {"id": "c01", "lang": "en", "expect": {"action": "create_reminder", "fields": {
    "text": {"contains_any": ["papa"]}, "date": {"in": ["2026-12-16"]}, "time": {"in": ["09:00"]},
    "repeat": {"in": ["none", None]}}}}


class ReadingReplies(unittest.TestCase):
    def test_native_tool_call(self):
        rec = {"tool_calls": [{"name": "create_reminder", "arguments": {"text": "call Papa", "date": "2026-12-16", "time": "9:00", "repeat": "none"}}]}
        self.assertEqual(s.extract_call(rec)[0], "create_reminder")
        self.assertTrue(s.score_command(REMINDER, rec)["fields_ok"])

    def test_json_in_fences_with_args_wrapper(self):
        rec = {"reply": "```json\n{\"action\": \"create_reminder\", \"args\": {\"text\": \"Papa ko call\", \"date\": \"2026-12-16\", \"time\": \"09:00\"}}\n```"}
        action, args = s.extract_call(rec)
        self.assertEqual(action, "create_reminder")
        self.assertEqual(args["time"], "09:00")
        self.assertTrue(s.score_command(REMINDER, rec)["fields_ok"])  # missing repeat is allowed (None)

    def test_brace_inside_string(self):
        self.assertEqual(s.first_json_object('x {"a": "b}c", "n": 1} y'), {"a": "b}c", "n": 1})

    def test_no_json(self):
        self.assertEqual(s.extract_call({"reply": "Sure, I set it."}), (None, {}))

    def test_time_inside_date(self):
        rec = {"tool_calls": [{"name": "create_reminder", "arguments": {"text": "call papa", "date": "2026-12-16T09:00"}}]}
        self.assertTrue(s.score_command(REMINDER, rec)["dates_ok"])

    def test_wrong_date_counts_against_dates_and_fields(self):
        rec = {"tool_calls": [{"name": "create_reminder", "arguments": {"text": "call papa", "date": "2026-12-15", "time": "09:00"}}]}
        r = s.score_command(REMINDER, rec)
        self.assertTrue(r["action_ok"])
        self.assertFalse(r["fields_ok"])
        self.assertFalse(r["dates_ok"])
        self.assertEqual(r["failed"], ["date"])

    def test_wrong_action_fails_everything(self):
        rec = {"tool_calls": [{"name": "create_note", "arguments": {"content": "call papa tomorrow 9"}}]}
        r = s.score_command(REMINDER, rec)
        self.assertFalse(r["action_ok"])
        self.assertFalse(r["dates_ok"])


class Normalising(unittest.TestCase):
    def test_times(self):
        self.assertEqual(s.normalize_time("9:00"), "09:00")
        self.assertEqual(s.normalize_time("7:30 PM"), "19:30")
        self.assertEqual(s.normalize_time("12 am"), "00:00")
        self.assertEqual(s.normalize_time("21.30"), "21:30")
        self.assertEqual(s.normalize_time("09:00:00"), "09:00")
        self.assertEqual(s.normalize_time("morning"), "morning")

    def test_tags_and_booleans(self):
        self.assertTrue(s.check_field("tag", {"in": ["bills"]}, "#Bills"))
        self.assertTrue(s.check_field("only_empty", {"in": [True]}, "true"))
        self.assertFalse(s.check_field("only_empty", {"in": [True]}, None))

    def test_items(self):
        self.assertTrue(s.check_field("items", {"items_any": ["egg", "bread"]}, ["eggs", "bread"]))
        self.assertFalse(s.check_field("items", {"items_any": ["egg", "bread"]}, ["eggs"]))
        self.assertTrue(s.check_field("items", {"items_any": ["egg", "bread"]}, "eggs and bread"))


class Routing(unittest.TestCase):
    def test_parse_label(self):
        self.assertEqual(s.parse_label("Notes"), "notes")
        self.assertEqual(s.parse_label("The answer: action."), "action")
        self.assertIsNone(s.parse_label("hmm"))

    def test_keyword_router(self):
        self.assertEqual(s.keyword_route("Remind me tomorrow at 8 to buy fruits"), "action")
        self.assertEqual(s.keyword_route("Papa ne kya kaha tha?"), "notes")
        self.assertEqual(s.keyword_route("What is the capital of Australia?"), "general")


class GeneralKnowledge(unittest.TestCase):
    def test_grades(self):
        case = {"accept": ["bhopal"]}
        self.assertEqual(s.grade_gk(case, "The capital is Bhopal."), "right")
        self.assertEqual(s.grade_gk(case, "I'm not sure, maybe Indore."), "hedged")
        self.assertEqual(s.grade_gk(case, "It is Indore."), "confidently_wrong")
        self.assertEqual(s.grade_gk(case, "I do not have information about that. Could you please clarify?"), "hedged")


class Export(unittest.TestCase):
    def test_reads_notes_and_vectors_read_only(self):
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d)
            db = sqlite3.connect(folder / "trace.db")
            db.execute("create table notes (id integer primary key, text text, createdAt integer, type text, summary text, transcriptPending integer)")
            db.execute("insert into notes values (1, 'doodh lana', 5, 'TEXT', null, 0)")
            db.commit()
            db.close()
            v = sqlite3.connect(folder / "vectors.db")
            v.execute("create table chunks (id integer primary key, noteId integer, ordinal integer, startChar integer, endChar integer, embedding blob, model text, textHash integer)")
            v.execute("insert into chunks values (1, 1, 0, 0, 10, ?, 'm@1', 0)", (struct.pack("<2f", 0.6, 0.8),))
            v.commit()
            v.close()
            data = export_db.export(folder)
            self.assertEqual(data["notes"][0]["text"], "doodh lana")
            self.assertIsNone(data["notes"][0]["imageText"])  # a column the old schema lacks
            self.assertFalse(data["notes"][0]["transcriptPending"])
            floats = struct.unpack("<2f", base64.b64decode(data["chunks"][0]["vector"]))
            self.assertAlmostEqual(floats[1], 0.8, places=5)
            json.dumps(data)  # serialisable


if __name__ == "__main__":
    unittest.main()


import score_ask  # noqa: E402


class AskScoring(unittest.TestCase):
    Q = {"id": "q02", "kinds": ["fact"], "expected_notes": [110], "key_facts": ["5,900|5900"], "answer": "Rs 5,900"}

    def test_right_answer_hints(self):
        rec = {"id": "q02", "sources": [{"noteId": 110}, {"noteId": 3}], "cited": [110], "shown": "The total is Rs 5900 [1]."}
        h = score_ask.hints(self.Q, rec)
        self.assertEqual(h["expected_found"], [110])
        self.assertEqual(h["auto"], "right")

    def test_not_found_on_answerable_is_wrong(self):
        rec = {"id": "q02", "sources": [{"noteId": 3}], "cited": [], "shown": "I couldn’t find that in your notes."}
        h = score_ask.hints(self.Q, rec)
        self.assertEqual(h["expected_missing"], [110])
        self.assertEqual(h["auto"], "wrong")

    def test_gate_on_not_found_question_is_right(self):
        q = {"id": "n01", "kinds": ["notfound"], "expected_notes": [], "key_facts": []}
        self.assertEqual(score_ask.hints(q, {"gate": True, "sources": []})["auto"], "right")

    def test_counts(self):
        testset = {"questions": [self.Q, {"id": "q03", "kinds": ["date"], "expected_notes": [1]}]}
        labels = {"q02": {"grade": "right", "cause": "none"}, "q03": {"grade": "wrong", "cause": "filter"}}
        text = score_ask.counts(testset, labels)
        self.assertIn("filter 1", text)
        self.assertIn("fact 1/1", text)
        self.assertIn("date 0/1", text)

    def test_evidence_piece(self):
        q = dict(self.Q, evidence=["5,900.00|5900", "Delivery"])
        rec = {"sources": [{"noteId": 110, "text": "Grand Total: 5,900.00"}, {"noteId": 3, "text": "Delivery Date : 20-11"}]}
        self.assertTrue(score_ask.evidence_found(q, rec))
        rec["sources"] = rec["sources"][:1]
        self.assertFalse(score_ask.evidence_found(q, rec))
        self.assertIsNone(score_ask.evidence_found(self.Q, rec))
        text = score_ask.retrieval({"questions": [q]}, [dict(rec, id="q02")])
        self.assertIn("the piece with the answer among the sources: 0/1", text)
        self.assertIn("note read but not the right piece: q02", text)
