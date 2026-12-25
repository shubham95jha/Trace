"""The microphone test's counting and order, without a phone, a sound or a model.

    <the venv python named in mic-test.py> -m unittest scripts/test_mic_test.py        (it needs numpy)
"""
import importlib.util
import sys
import tempfile
import unittest
from collections import Counter
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("mic_test", HERE / "mic-test.py")
mic = importlib.util.module_from_spec(spec)
sys.modules["mic_test"] = mic
spec.loader.exec_module(mic)

SIX = [mic.TODAY, mic.AGAIN] + mic.OTHERS


def results(today, again, other, rounds=3):
    """Each argument: words changed in every round, of 200."""
    return {r + 1: {mic.TODAY: today[r], mic.AGAIN: again[r], "MIC": other[r]} for r in range(rounds)}


class Order(unittest.TestCase):
    def test_every_setting_once_per_clip(self):
        for settings in (SIX, SIX[:5], SIX[:3]):
            for r in range(3):
                for c in range(len(mic.CLIPS)):
                    self.assertEqual(sorted(settings), sorted(mic.order(settings, c, r)))

    def test_no_setting_gets_the_better_places(self):
        places, before = Counter(), Counter()
        for r in range(3):
            for c in range(len(mic.CLIPS)):
                o = mic.order(SIX, c, r)
                places.update((s, i) for i, s in enumerate(o))
                before.update(zip(o, o[1:]))
        self.assertEqual(36, len(places))
        self.assertLessEqual(max(places.values()) - min(places.values()), 2)
        self.assertEqual(30, len(before))  # every setting comes right after every other one
        self.assertLessEqual(max(before.values()) - min(before.values()), 2)

    def test_another_order_every_round(self):
        self.assertNotEqual(mic.order(SIX, 0, 0), mic.order(SIX, 0, 1))


class Bar(unittest.TestCase):
    def passes(self, *a, **k):
        rows, _, answer = mic.verdicts(results(*a, **k), 200)
        return next(r for r in rows if r["setting"] == "MIC")["passes"], answer

    def test_clearly_better_in_every_round(self):
        ok, answer = self.passes([60, 60, 60], [60, 60, 60], [30, 32, 28])
        self.assertTrue(ok)
        self.assertIn("MIC passes", answer)

    def test_a_small_lead_is_not_enough(self):
        ok, answer = self.passes([60, 60, 60], [60, 60, 60], [56, 56, 56])
        self.assertFalse(ok)
        self.assertIn("keep today's", answer)

    def test_better_on_average_but_worse_in_one_round(self):
        self.assertFalse(self.passes([60, 60, 60], [60, 60, 60], [10, 10, 62])[0])

    def test_today_against_itself_moves_as_much(self):
        self.assertFalse(self.passes([70, 70, 70], [40, 40, 40], [36, 36, 36])[0])

    def test_never_before_all_rounds(self):
        ok, answer = self.passes([60], [60], [10], rounds=1)
        self.assertFalse(ok)
        self.assertIn("1 of 3", answer)

    def test_too_easy_is_no_answer(self):
        ok, answer = self.passes([20, 20, 20], [20, 20, 20], [0, 0, 0])
        self.assertFalse(ok)
        self.assertIn("No answer", answer)

    def test_too_hard_is_no_answer_either(self):
        ok, answer = self.passes([90, 90, 90], [90, 90, 90], [40, 40, 40])
        self.assertFalse(ok)
        self.assertIn("nearer", answer)


class Counting(unittest.TestCase):
    def test_words_go_to_their_clip(self):
        reference = "H\t0\taaj\tSAME\taaj\t0\nH\t1\tkal\tSAME\tkal\t1\nH\t1000\tghar\tSAME\tghar\t2\n"
        heard = "H\t0\taaj\tSAME\taaj\t0\nM\t0\t\tMISSED\tkal\t1\nH\t1000\tgar\tNEAR\tghar\t2\nH\t1001\thai\tEXTRA\t\t-1\n"
        changed, size = mic.read_alignment({"REFERENCE": reference, "x": heard}, ["a", "b"])
        self.assertEqual({"a": 2, "b": 1}, size)
        self.assertEqual({"a": 1, "b": 2}, changed["x"])
        self.assertEqual({"a": 0, "b": 0}, changed["REFERENCE"])


class Hearing(unittest.TestCase):
    def setUp(self):
        rng = np.random.default_rng(3)
        loud = np.repeat(rng.uniform(0, 1, 40) ** 2, mic.SR // 10)  # a "clip" whose loudness changes 10 times a second
        self.clip = (rng.normal(0, 0.1, len(loud)) * loud).astype(np.float32)
        self.noise = rng.normal(0, 0.002, len(loud) + 2 * mic.SR).astype(np.float32)

    def test_finds_a_quiet_clip_and_where_it_starts(self):
        x = self.noise.copy()
        x[mic.SR:mic.SR + len(self.clip)] += self.clip * 0.3
        fit, at = mic.heard(self.clip, x)
        self.assertGreater(fit, 0.8)
        self.assertAlmostEqual(1.0, at, delta=0.05)

    def test_only_noise_silence_or_too_short(self):
        self.assertLess(mic.heard(self.clip, self.noise)[0], 0.5)
        self.assertEqual(0.0, mic.heard(self.clip, np.zeros_like(self.noise))[0])
        self.assertEqual(0.0, mic.heard(self.clip, self.clip[:mic.SR])[0])


class FakePhone(mic.MadeUpRoom):
    """A phone where a call comes in during the second clip, or the cable comes out at recording [breaks_at]."""

    def __init__(self, breaks_at=None):
        super().__init__()
        self.breaks_at, self.asked, self.made = breaks_at, 0, []

    def ready(self):
        self.asked += 1
        return self.asked == 5  # 1 = at the start, 2 and 3 = around the first clip, 5 = after the second one

    def record(self, setting, wav, seconds, seed=None):
        if len(self.made) == self.breaks_at:
            raise mic.Stop("cable")
        self.made.append((Path(wav).stem, setting))
        return super().record(setting, wav, seconds, seed)


class GoingOn(unittest.TestCase):
    """A run over two short made-up clips, without the model."""

    def setUp(self):
        rng = np.random.default_rng(5)
        make = lambda: (rng.normal(0, 0.1, mic.SR) * np.repeat(rng.uniform(0, 1, 10), mic.SR // 10)).astype(np.float32)
        self.clips = {"one": make(), "two": make()}
        self.kept = mic.load_clips, mic.Reader, mic.report, mic.check_sound
        mic.load_clips, mic.Reader = lambda: self.clips, lambda: None
        mic.report, mic.check_sound = lambda *a: None, lambda *a: None
        self.folder = Path(self.enterContext(tempfile.TemporaryDirectory()))
        mic.save_state(self.folder, {"step": 0, "settings": SIX})
        self.args = type("Args", (), {"command": "run", "rounds": 1})

    def tearDown(self):
        mic.load_clips, mic.Reader, mic.report, mic.check_sound = self.kept

    def test_a_clip_with_a_call_in_it_is_recorded_again(self):
        phone = FakePhone()
        mic.run(self.args, phone, self.folder, True)
        self.assertEqual({"one0dB": 6, "two0dB": 12}, Counter(name for name, _ in phone.made))

    def test_goes_on_at_the_clip_where_it_stopped(self):
        with self.assertRaises(mic.Stop):
            mic.run(self.args, FakePhone(breaks_at=8), self.folder, True)
        phone = FakePhone()
        phone.ready = lambda: False
        mic.run(self.args, phone, self.folder, True)
        self.assertEqual({"two0dB": 6}, Counter(name for name, _ in phone.made))


class Loudness(unittest.TestCase):
    """How loud it plays, from the share of words today's setting changes at each step."""

    def find(self, *shares):
        shares, kept, state = iter(shares), (mic.count, mic.played), {}
        mic.count = lambda *a: ({"today": {"c": next(shares)}}, {"c": 100})
        mic.played = lambda *a: {}
        try:
            with tempfile.TemporaryDirectory() as d:
                mic.find_loudness(mic.MadeUpRoom(), {}, None, Path(d), state)
        finally:
            mic.count, mic.played = kept
        return state["step"]

    def test_stops_where_it_is_hard_enough(self):
        self.assertEqual(0, self.find(25))
        self.assertEqual(-12, self.find(5, 11, 20))
        self.assertEqual(-24, self.find(5, 6, 7, 9, 14))

    def test_goes_back_half_a_step_when_it_gets_too_hard(self):
        self.assertEqual(-9, self.find(5, 11, 60))

    def test_too_near_or_too_far_is_said_before_the_long_part(self):
        for shares in ([70], [1, 2, 3, 4, 5]):
            with self.assertRaises(mic.Stop):
                self.find(*shares)


class Phone(unittest.TestCase):
    def test_a_call_on_either_sim_or_no_answer_means_hands_off(self):
        self.assertTrue(mic.no_call("mCallState=0\n mCallState=0"))
        self.assertFalse(mic.no_call("mCallState=0\n mCallState=2"))
        self.assertFalse(mic.no_call(""))

    def test_only_the_recording_service_counts_as_recording(self):
        line = "  * ServiceRecord{2cc8a57 u0 app.trace.android.debug/app.trace.android.%s c:android}"
        self.assertFalse(mic.recording(line % "watcher.RequestListenerService"))
        self.assertTrue(mic.recording(line % "conversation.ConversationService"))
        self.assertFalse(mic.recording("(nothing)"))


if __name__ == "__main__":
    unittest.main()
