#!/usr/bin/env python3
"""Which of Android's microphone settings gives the best Hindi transcript? (decisions 870-873)

  V=C:/Users/Shubham/Desktop/second/speech-test/.venv/Scripts/python.exe        (it has numpy and sherpa-onnx)
  $V scripts/mic-test.py run        on the phone evening: checks, then 3 rounds, then the table. About 45 minutes.
  $V scripts/mic-test.py check      only the checks, and one clip to see that the phone hears this PC (2 minutes)
  $V scripts/mic-test.py probe      only which settings the phone has; plays nothing (half a minute)
  $V scripts/mic-test.py score      the table again, from what is already recorded
  $V scripts/mic-test.py clips      which clips it plays
  $V scripts/mic-test.py rehearse   everything without a phone and without a sound: made-up rooms instead

The PC plays Hindi clips, "Trace test" on the phone beside it records them with each setting in turn, and the PC turns the
recordings into text with the phone's own steps (transcript-eval/replay.py, "base").

What it counts: words that come out DIFFERENT from the text of the clean clip played straight into the model. Nobody
has checked the clips' texts by hand, so this is what the air and the microphone spoil, not "wrong words". Correct
`labels-draft.md` in the results folder, save it as `labels.md`, run `score` again, and it counts wrong words.

Fair play: every clip is recorded with all settings back to back, and the order changes from clip to clip and round to
round, so noise or heat hits all of them alike. Today's setting is in there twice: how far those two are apart is chance.
Stopped halfway? Run the same command again: it goes on at the clip where it stopped. A new place or volume needs --fresh.

It only uses Trace test (app.trace.android.trial), taps nothing, and starts nothing during a call. Results and recordings
go to local-audio/mic-test/ in the main checkout, which is not in git.
"""
import argparse
import json
import re
import subprocess
import sys
import threading
import time
import wave
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE / "transcript-eval")]
import devfiles  # noqa: E402

PACKAGE = "app.trace.android.trial"
SCREEN = f"{PACKAGE}/app.trace.android.trial.MicTestActivity"
devfiles.PACKAGE = PACKAGE  # so nothing here can read Trace dev
SR = 16000
TODAY = "VOICE_RECOGNITION"
AGAIN = TODAY + "-again"  # the same setting a second time: the difference is chance
OTHERS = ["MIC", "UNPROCESSED", "CAMCORDER", "VOICE_COMMUNICATION"]

# The bar, written down before anything was recorded (decision 871).
ROUNDS = 3
BAR_POINTS = 5.0       # at least this many points fewer changed words than today's setting, over all rounds
HARD_ENOUGH = 12.0     # today's setting must change at least this many percent, or there's nothing to improve
TOO_HARD = 35.0        # and not more than this: chance grows with it, and the bar was measured at 19 and 29 percent

# (name, file under speech-test/, from s, to s, who). Cut in pauses. Left out: "meeting snippet" (a work call with other
# people in it) and "hindi and english" (mostly English, which this model can't write).
CLIPS = [
    ("own-1", "phone-test/audio/hindi.wav", 3.1, 12.5, "A"),
    ("own-2", "phone-test/audio/hindi.wav", 14.2, 22.9, "A"),
    ("own-3", "phone-test/audio/hindi.wav", 26.5, 33.5, "A"),
    ("own-4", "phone-test/audio/hindi.wav", 35.1, 49.4, "A"),
    ("own-5", "phone-test/audio/hindi.wav", 50.0, 55.8, "A"),
    # One long breath, cut at its quietest moments: whole, it was a third of all words and came out whole or not at all.
    ("box-1", "phone-test/audio/hindi_2.wav", 2.8, 12.72, "B"),
    ("box-2", "phone-test/audio/hindi_2.wav", 12.72, 18.72, "B"),
    ("box-3", "phone-test/audio/hindi_2.wav", 18.72, 27.2, "B"),
    ("box-4", "phone-test/audio/hindi_2.wav", 27.2, 32.4, "B"),
    ("read-1", "samples/common_voice_hi_23796065.mp3", 0.6, 3.6, "C"),
    ("read-2", "samples/common_voice_hi_40904697.mp3", 0.5, 6.0, "D"),
    ("read-3", "samples/common_voice_hi_41429198.mp3", 0.4, 6.4, "E"),
    ("read-4", "samples/common_voice_hi_41429259.mp3", 0.7, 4.7, "F"),
    ("read-5", "samples/common_voice_hi_41666099.mp3", 0.2, 10.6, "G"),
]
LOUDNESS_CLIPS = ["own-1", "own-4", "box-2", "box-3", "read-2", "read-5"]  # to find a loudness that is hard enough
STEPS_DB = [0, -6, -12, -18, -24]
BEFORE_S, AFTER_S = 0.5, 0.8


class Stop(Exception):
    """Something a person has to put right. What is recorded so far is kept."""


# ---------- sound ----------

def speech_test():
    return next(p / "speech-test" for p in HERE.parents if (p / "speech-test" / "models").exists())


def level_db(x):
    return 20 * np.log10(max(float(np.sqrt(np.mean(np.asarray(x, dtype=np.float64) ** 2))), 1e-9))


def even_loudness(x, target=-23.0):
    """Every clip equally loud, so one volume suits all of them. Never into clipping."""
    gain = 10 ** ((target - level_db(x)) / 20)
    return (x * min(gain, 0.9 / max(float(np.max(np.abs(x))), 1e-9))).astype(np.float32)


def load_clips():
    done = {}
    for name, file, start, end, _ in CLIPS:
        raw = subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-i", str(speech_test() / file), "-f", "f32le", "-ac", "1",
                              "-ar", str(SR), "-"], capture_output=True, check=True).stdout
        done[name] = even_loudness(np.frombuffer(raw, dtype=np.float32)[int(start * SR):int(end * SR)])
    return done


def write_wav(path, x):
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(SR)
        w.writeframes((np.clip(x, -1, 1) * 32767).astype("<i2").tobytes())


def read_wav(path):
    with wave.open(str(path), "rb") as w:
        assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (SR, 1, 2), path
        return np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").astype(np.float32) / 32768


def loudness_curve(x, step=320):
    """The loudness every 20 ms, in dB, without its average: the shape stays the same however quiet the recording is."""
    n = len(x) // step
    e = 10 * np.log10(np.mean(x[:n * step].reshape(n, step).astype(np.float64) ** 2, axis=1) + 1e-9)
    e = np.maximum(e, np.max(e) - 35)
    return e - e.mean()


def heard(clip, recording):
    """(how much of the clip's rhythm is in the recording, 0..1, and where it starts in s). About 0 if it isn't there."""
    a, b = loudness_curve(clip), loudness_curve(recording)
    if len(b) < len(a) or not np.any(recording):
        return 0.0, 0.0
    best = (0.0, 0)
    for lag in range(len(b) - len(a) + 1):
        part = b[lag:lag + len(a)] - b[lag:lag + len(a)].mean()
        size = float(np.linalg.norm(a) * np.linalg.norm(part))
        best = max(best, (float(a @ part) / size if size else 0.0, lag))
    return best[0], best[1] * 0.02


# ---------- the order ----------

def order(settings, clip_no, round_no):
    """A balanced square: over the clips every setting is equally often first, second, ... and (with an even number of
    them) equally often right after each other one. Every round goes on where the last one ended."""
    n = len(settings)
    first = [0] + [(k + 1) // 2 if k % 2 else n - k // 2 for k in range(1, n)]
    shift = clip_no + round_no * (len(CLIPS) + 1)
    return [settings[(f + shift) % n] for f in first]


# ---------- the phone ----------

VOLUME = r"""
Add-Type -TypeDefinition @'
using System; using System.Runtime.InteropServices;
[Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IVol { int a(); int b(); int c(); int d(); int e(); int f(); int GetMasterVolumeLevelScalar(out float v);
  int g(); int h(); int i(); int j(); int k(); int GetMute([MarshalAs(UnmanagedType.Bool)] out bool m); }
[Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IDev { int Activate(ref Guid id, int c, IntPtr p, [MarshalAs(UnmanagedType.IUnknown)] out object o); }
[Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IEnum { int x(); int GetDefaultAudioEndpoint(int flow, int role, out IDev d); }
[ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")] public class Enum0 {}
public static class Vol { public static string Get() { IDev d; object o; float v; bool m; var id = typeof(IVol).GUID;
  Marshal.ThrowExceptionForHR(((IEnum)new Enum0()).GetDefaultAudioEndpoint(0, 1, out d));
  Marshal.ThrowExceptionForHR(d.Activate(ref id, 23, IntPtr.Zero, out o)); var a = (IVol)o;
  a.GetMasterVolumeLevelScalar(out v); a.GetMute(out m); return (int)Math.Round(v * 100) + " " + m; } }
'@
[Vol]::Get()
"""


def pc_volume():
    """(volume in percent, muted) of the speaker Windows plays through now."""
    out = subprocess.run(["powershell", "-NoProfile", "-Command", "-"], input=VOLUME + "\n", capture_output=True, text=True, timeout=60).stdout
    m = re.search(r"(\d+) (True|False)", out)
    if not m:
        raise Stop("This PC has no speaker Windows can play through.")
    return int(m.group(1)), m.group(2) == "True"


class Phone:
    """Trace test on the phone, over adb."""

    def __init__(self):
        self.answers, self.log, self.count = [], None, 0

    def shell(self, command, timeout=60):
        done = devfiles.run("shell", command, timeout=timeout)
        if done.returncode != 0:
            text = (done.stderr or done.stdout).decode("utf-8", errors="replace").strip()
            raise Stop(f"The phone didn't answer ({text[:200]}). Is the cable in, and USB debugging allowed?")
        return done.stdout.decode("utf-8", errors="replace")

    def ready(self):
        """Before every clip. A call is waited out; a locked, warm or missing phone stops the run."""
        said = False
        while not no_call(self.shell("dumpsys telephony.registry")):
            if not said:
                print("  A call is on: waiting until it's over.", flush=True)
                said = True
            time.sleep(15)
        if "isKeyguardShowing=false" not in self.shell("dumpsys window") or "mWakefulness=Awake" not in self.shell("dumpsys power"):
            raise Stop("The phone is locked or its screen is off: unlock it and start again.")
        status = re.search(r"Thermal Status: (\d)", self.shell("dumpsys thermalservice"))
        warm = int(re.search(r"temperature: (\d+)", self.shell("dumpsys battery")).group(1)) / 10
        if not status or status.group(1) not in "01" or warm > 41:
            raise Stop(f"The phone is too warm ({warm} C): let it cool down, then start again.")
        return said

    def prepare(self):
        """Once at the start: the app is there, nothing else uses the microphone, and which settings work."""
        if f"package:{PACKAGE}\n" not in self.shell("pm list packages").replace("\r", ""):
            raise Stop("Trace test isn't on the phone: python scripts/trace-test.py install")
        for app in ("app.trace.android", "app.trace.android.debug"):
            if recording(self.shell(f"dumpsys activity services {app}")):
                raise Stop(f"{app} is recording or transcribing: wait until it's done.")
        self.shell(f"pm grant {PACKAGE} android.permission.RECORD_AUDIO")
        self.listen()
        self.ask("clear")
        return self.ask("probe", timeout=30)["more"]

    def listen(self):
        self.log = subprocess.Popen([devfiles.adb_path(), "logcat", "-v", "raw", "-T", "1", "-s", "TraceMicTest:I"], stdout=subprocess.PIPE)

        def read(pipe):
            for line in pipe:
                if line.startswith(b"{"):
                    self.answers.append(json.loads(line))
        threading.Thread(target=read, args=(self.log.stdout,), daemon=True).start()
        time.sleep(1)

    def close(self):
        if self.log:
            self.log.terminate()

    def wait(self, name, events, timeout):
        end = time.time() + timeout
        while time.time() < end:
            for a in list(self.answers):
                if a["id"] == name and a["event"] in events + ("failed",):
                    if a["event"] == "failed":
                        raise Stop("The recorder on the phone said: " + a["more"].get("why", "?"))
                    return a
            if self.log.poll() is not None:
                raise Stop("Lost the phone. Plug it in again and start again.")
            time.sleep(0.03)
        raise Stop("The recorder on the phone doesn't answer. Is Trace test from this branch installed, and the phone unlocked?")

    def start(self, what, extra=""):
        self.count += 1
        name = f"{int(time.time())}-{self.count}"
        out = self.shell(f"am start --activity-single-top -n {SCREEN} --es do {what} --es id {name} {extra}")
        if "Error" in out:
            raise Stop("The recorder isn't in this Trace test: install the one from this branch. " + out.strip()[-200:])
        return name

    def ask(self, what, timeout=15):
        return self.wait(self.start(what), ("done",), timeout)

    def record(self, setting, wav, seconds, seed=None):
        """Plays [wav] while the phone records with [setting]. Returns the recording and what the phone says about it."""
        import winsound
        ms = int((BEFORE_S + seconds + AFTER_S) * 1000)
        name = self.start("record", f"--es source {setting} --ei ms {ms}")
        self.wait(name, ("started",), 15)
        time.sleep(BEFORE_S)
        winsound.PlaySound(str(wav), winsound.SND_FILENAME | winsound.SND_NODEFAULT)
        said = self.wait(name, ("done",), 15)["more"]
        data = devfiles.read(f"files/voice/mic-test-{name}.wav")
        if not data:
            raise Stop("The recording didn't arrive from the phone.")
        return np.frombuffer(data[44:], dtype="<i2").astype(np.float32) / 32768, said

    def tidy(self):
        self.ask("clear")


def no_call(registry):
    calls = re.findall(r"mCallState=(\d)", registry)
    return bool(calls) and all(c == "0" for c in calls)


def recording(services):
    """Is a Trace app recording or transcribing? Its notification watcher is always in this list and doesn't matter."""
    return bool(re.search(r"ServiceRecord\{[^}]*ConversationService", services))


class MadeUpRoom:
    """Stands in for the phone and the speaker: an echo, a small speaker without bass, and noise. [helps] = by how many dB
    a setting hears less noise than today's. For trying the script, and for finding out how large chance is."""

    def __init__(self, noise_db=-45.0, helps=None):
        self.noise_db, self.helps, self.calls = noise_db, helps or {}, 0
        rng = np.random.default_rng(7)
        t = np.arange(int(0.35 * SR)) / SR
        self.echo = rng.normal(size=len(t)) * np.exp(-t / 0.06) * 0.045
        self.echo[0] = 1.0

    def ready(self):
        return False

    def prepare(self):
        return {"unprocessed": "true", "sources": {s: {"peak": 100, "asked": 0, "really": {}} for s in [TODAY] + OTHERS}}

    def close(self):
        pass

    def tidy(self):
        pass

    def record(self, setting, wav, seconds, seed=None):
        self.calls += 1
        rng = np.random.default_rng(self.calls if seed is None else seed)
        x = read_wav(wav)
        n = len(x) + len(self.echo)
        size = 1 << (n - 1).bit_length()
        spectrum = np.fft.rfft(x, size) * np.fft.rfft(self.echo, size)
        spectrum[np.fft.rfftfreq(size, 1 / SR) < 180] *= 0.1
        x = np.fft.irfft(spectrum, size)[:n]
        x = np.concatenate([np.zeros(int((BEFORE_S + rng.uniform(0.05, 0.2)) * SR)), x, np.zeros(int(AFTER_S * SR))])
        noise = np.convolve(rng.normal(size=len(x)), np.ones(4) / 2, "same")  # more low than high, like a room
        noise *= 10 ** ((self.noise_db + rng.normal(0, 1.5) - self.helps.get(setting, 0)) / 20) / np.std(noise)
        return (np.round(np.clip(x + noise, -1, 1) * 32767) / 32768).astype(np.float32), {"peak": 1000, "silenced": False}


# ---------- text and counting ----------

class Reader:
    """Sound to words, the way the phone's Conversation mode does it (replay.py's "base")."""

    def __init__(self):
        import replay
        self.replay, self.model = replay, replay.Sherpa()

    def words(self, x):
        return [w["w"] for s, e in self.replay.vad_pieces(x, self.replay.PHONE_VAD)
                for w in self.model.words(x[int(s * SR):int(e * SR)])]


def count(folder, reference, texts):
    """{text name: {clip: words not the same}} and {clip: words}, counted by the app's own word comparison.

    tools/transcript-score sees one long text, one line per clip; the ids say which clip a word belongs to."""
    import score as scorer
    names = list(reference)
    folder.mkdir(parents=True, exist_ok=True)
    ref = folder / "reference.md"
    ref.write_text("\n".join(f"[00:{i:02d}] Speaker 1: {' '.join(reference[c])}" for i, c in enumerate(names)) + "\n", encoding="utf-8")
    engines = []
    for name, text in dict(texts, REFERENCE=reference).items():
        rows = [f"{i * 1000 + k}\t{i}\t{w}" for i, c in enumerate(names) for k, w in enumerate(text.get(c, []))]
        (folder / f"{name}.tsv").write_text("\n".join(rows) + "\n", encoding="utf-8")
        engines.append((name, folder / f"{name}.tsv"))
    for i in range(0, len(engines), 20):  # Windows limits how long a command may be
        scorer.gradle_align(ref, "all", folder / "align", engines[i:i + 20])
    return read_alignment({n: (folder / "align" / f"{n}.align.tsv").read_text(encoding="utf-8") for n, _ in engines}, names)


def read_alignment(tables, names):
    clip_of = {}  # which clip each word of the reference is in, from the reference compared with itself
    for line in tables["REFERENCE"].splitlines():
        kind, number, _, verdict, _, index = line.split("\t")
        clip_of[int(index)] = names[int(number) // 1000]
    size = {c: sum(1 for v in clip_of.values() if v == c) for c in names}
    changed = {}
    for text, table in tables.items():
        changed[text] = dict.fromkeys(names, 0)
        for line in table.splitlines():
            kind, number, _, verdict, _, index = line.split("\t")
            if verdict not in ("SAME", "UNCLEAR"):
                changed[text][clip_of[int(index)] if int(index) >= 0 else names[int(number) // 1000]] += 1
    return changed, size


def verdicts(changed, words):
    """changed: {round: {setting: words changed}}, words: words per round. The rows of the table, and the answer.

    A setting passes if it changes at least BAR_POINTS points fewer words than today's over all rounds, fewer in every
    single round, and its lead is more than twice the largest difference between the two runs of today's setting."""
    rounds = sorted(changed)
    percent = lambda n: 100 * n / words
    today = {r: (changed[r][TODAY] + changed[r][AGAIN]) / 2 for r in rounds}
    chance = max(abs(percent(changed[r][TODAY] - changed[r][AGAIN])) for r in rounds)
    average = percent(sum(today.values()) / len(rounds))
    rows = []
    for s in changed[rounds[0]]:
        each = [percent(today[r] - changed[r][s]) for r in rounds]
        lead = sum(each) / len(each)
        rows.append({"setting": s, "changed": average - lead, "lead": lead, "each": each,
                     "passes": s not in (TODAY, AGAIN) and len(rounds) >= ROUNDS and lead >= BAR_POINTS and min(each) > 0
                     and lead > 2 * abs(percent(sum(changed[r][TODAY] - changed[r][AGAIN] for r in rounds) / len(rounds)))})
    if not HARD_ENOUGH <= average <= TOO_HARD:
        for r in rows:
            r["passes"] = False
    rows.sort(key=lambda r: r["changed"])
    winners = [r["setting"] for r in rows if r["passes"]]
    if len(rounds) < ROUNDS:
        answer = f"Not decided yet: {len(rounds)} of {ROUNDS} rounds."
    elif average < HARD_ENOUGH:
        answer = "No answer: today's setting already hears nearly everything here. Put the phone further away and run it with --fresh."
    elif average > TOO_HARD:
        answer = f"No answer: today's setting loses over {TOO_HARD:g} % here, and chance is too large then. Put the phone nearer and run it with --fresh."
    elif winners:
        answer = f"{winners[0]} passes the bar. Next: the same run with --fresh from another place, before the app changes."
    else:
        answer = f"No setting is at least {BAR_POINTS:g} points better in every round: keep today's."
    return rows, chance, answer


def table(rows, chance, words, rounds):
    lines = [f"{'setting':24s} {'changed words':>13s} {'better by':>10s}   each round"]
    for r in rows:
        lines.append(f"{r['setting']:24s} {r['changed']:11.1f} % {r['lead']:+9.1f}    " + "  ".join(f"{e:+.1f}" for e in r["each"])
                     + ("   PASSES" if r["passes"] else ""))
    lines.append(f"{words} words per round, {rounds} round(s). Today's setting against itself: up to {chance:.1f} points apart in one round.")
    return "\n".join(lines)


# ---------- the run ----------

def folder_for(rehearsal):
    return speech_test().parent / "local-audio" / ("mic-test-rehearsal" if rehearsal else "mic-test")


def load_state(folder):
    f = folder / "state.json"
    return json.loads(f.read_text(encoding="utf-8")) if f.exists() else {}


def save_state(folder, state):
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "state.json").write_text(json.dumps(state, indent=1), encoding="utf-8")


def played(folder, clips, step):
    """The clips as files at this loudness, with half a breath of near-silence first (speakers fade in)."""
    files = {}
    for name, x in clips.items():
        files[name] = folder / "played" / f"{name}{step}dB.wav"
        write_wav(files[name], np.concatenate([np.random.default_rng(1).normal(0, 1e-4, SR // 5), x * 10 ** (step / 20)]))
    return files


def one(phone, setting, name, file, clip):
    """One recording. If the clip isn't in it (a hiccup, a slammed door), once more; the second try counts whatever it is."""
    for attempt in (1, 2):
        x, said = phone.record(setting.removesuffix("-again"), file, len(clip) / SR + 0.2)
        fit, at = heard(clip, x)
        if fit >= 0.5 and not said.get("silenced"):
            break
        print(f"    {name} with {setting}: the clip is hard to find in the recording ({fit:.2f})"
              + (", once more" if attempt == 1 else ", kept"), flush=True)
    return x, dict(said, fit=round(fit, 2), at=round(at, 2), level_db=round(level_db(x), 1))


def check_sound(phone, clips, folder, rehearsal):
    """The PC's sound is on, and the phone hears it."""
    if not rehearsal:
        volume, muted = pc_volume()
        print(f"PC volume {volume} %" + (", MUTED" if muted else ""))
        if muted or volume < 20:
            raise Stop("Turn the PC's sound on (50 % is a good start).")
    x, said = phone.record(TODAY, played(folder, {"own-5": clips["own-5"]}, 0)["own-5"], len(clips["own-5"]) / SR + 0.2)
    if not np.any(x) or said.get("silenced"):
        raise Stop("The phone's microphone gives only silence. Is microphone access switched off in Quick Settings, or another app recording?")
    fit, at = heard(clips["own-5"], x)
    print(f"The phone hears the PC: match {fit:.2f} (needs 0.60), {at:.1f} s after it started recording, level {level_db(x):.0f} dB")
    if fit < 0.6 or np.max(np.abs(x)) > 0.99:
        raise Stop("The phone doesn't hear the clip well." + (" It's too loud: turn the PC down." if np.max(np.abs(x)) > 0.99 else
                   " Turn the PC up, check that the sound isn't going to headphones, and put the phone nearer."))


def choose_settings(probe):
    """Drops what this phone doesn't have."""
    settings = [TODAY, AGAIN]
    for s in OTHERS:
        got = probe["sources"].get(s, {})
        if "why" in got:
            print(f"{s}: not on this phone ({got['why']})")
        else:
            settings.append(s)
            print(f"{s}: works, {json.dumps(got.get('really', {}))}")
            if s == "UNPROCESSED" and probe["unprocessed"] != "true":  # so on the Pixel 9, yet its sound differs (873)
                print("  (the phone doesn't promise that it's really unprocessed; it's tried all the same)")
    if len(settings) < 3:
        raise Stop("This phone has no other setting to compare.")
    return settings


def find_loudness(phone, clips, reader, folder, state):
    """Plays a few clips with today's setting, quieter each time, until about one word in five changes. These recordings
    don't count later: picking a loudness where today's setting did badly by chance would favour all the others."""
    names = [n for n in LOUDNESS_CLIPS if n in clips]
    clean = {n: reader.words(clips[n]) for n in names}
    for step in STEPS_DB:
        phone.ready()
        files = played(folder, clips, step)
        texts = {n: reader.words(phone.record(TODAY, files[n], len(clips[n]) / SR + 0.2)[0]) for n in names}
        changed, size = count(folder / "score" / "loudness", clean, {"today": texts})
        share = 100 * sum(changed["today"].values()) / sum(size.values())
        print(f"Loudness {step} dB: today's setting changes {share:.0f} % of the words", flush=True)
        if share > TOO_HARD:
            if step == 0:
                raise Stop("Too much is lost already. Put the phone nearer, turn the PC up a little, or find a quieter room.")
            step += 3  # between this one and the one before
            break
        if share >= HARD_ENOUGH + 6:
            break
    else:
        if share < HARD_ENOUGH:
            raise Stop("Nearly every word survives even at the quietest. Put the phone further away (twice as far) and start again.")
    state["step"] = step
    save_state(folder, state)


def run(args, phone, folder, rehearsal=False):
    clips, reader, state = load_clips(), Reader(), load_state(folder)
    print("Checking the phone and the sound...")
    phone.ready()
    probe = phone.prepare()
    check_sound(phone, clips, folder, rehearsal)
    if "settings" not in state:
        state["settings"], state["probe"] = choose_settings(probe), probe
        save_state(folder, state)
    if args.command == "check":
        print("All good. Leave the phone there and start: mic-test.py run")
        return
    if "step" not in state:
        find_loudness(phone, clips, reader, folder, state)
    settings, files = state["settings"], played(folder, clips, state["step"])
    pass_s = sum(len(c) / SR + 3 for c in clips.values()) * len(settings)
    print(f"{len(settings)} recordings per clip, {len(clips)} clips, about {pass_s / 60:.0f} minutes per round. Leave the phone and the volume alone.")
    for r in range(args.rounds):
        for i, (name, clip) in enumerate(clips.items()):
            place = folder / "rounds" / f"round-{r + 1}" / name
            if (place / "done.json").exists():
                continue
            while True:  # a clip counts only if all its settings were recorded without a call in between
                phone.ready()
                notes = {}
                for s in order(settings, i, r):
                    x, notes[s] = one(phone, s, name, files[name], clip)
                    write_wav(place / f"{s}.wav", x)
                if not phone.ready():
                    break
                print("  A call came in between: this clip again.")
            (place / "done.json").write_text(json.dumps(notes, indent=1), encoding="utf-8")
            phone.tidy()
            print(f"round {r + 1}, clip {i + 1} of {len(clips)}", flush=True)
        report(folder, clips, reader, state)


def report(folder, clips, reader, state):
    """The table for every finished round. Texts are kept next to the recordings, so scoring again is quick."""
    texts, rounds = {}, []
    for place in sorted((folder / "rounds").glob("round-*"), key=lambda p: int(p.name.split("-")[1])):
        if not all((place / c / "done.json").exists() for c in clips):
            continue
        r = int(place.name.split("-")[1])
        rounds.append(r)
        for s in state["settings"]:
            texts[f"r{r}.{s}"] = {}
            for c in clips:
                kept = place / c / f"{s}.txt"
                if not kept.exists():
                    kept.write_text(" ".join(reader.words(read_wav(place / c / f"{s}.wav"))), encoding="utf-8")
                texts[f"r{r}.{s}"][c] = kept.read_text(encoding="utf-8").split()
    if not rounds:
        print("No finished round yet.")
        return None
    clean = {c: reader.words(x) for c, x in clips.items()}
    draft = folder / "labels-draft.md"
    draft.write_text("".join(f"{c}: {' '.join(w)}\n" for c, w in clean.items()), encoding="utf-8")
    checked = folder / "labels.md"
    reference = dict(re.findall(r"^([\w-]+): (.*)$", checked.read_text(encoding="utf-8"), re.M)) if checked.exists() else {}
    if set(reference) == set(clips):
        print("Counting against your checked texts (labels.md): real wrong words.")
        reference = {c: reference[c].split() for c in clips}
    else:
        reference = clean
    changed, size = count(folder / "score" / "rounds", reference, dict(texts, CLEAN=clean))
    words = sum(size.values())
    by_round = {r: {s: sum(changed[f"r{r}.{s}"].values()) for s in state["settings"]} for r in rounds}
    rows, chance, answer = verdicts(by_round, words)
    out = table(rows, chance, words, len(rounds)) + f"\nThe clean clips themselves, the best possible: {100 * sum(changed['CLEAN'].values()) / words:.1f} %\n{answer}"
    print("\n" + out + "\n", flush=True)
    (folder / "results.md").write_text("```\n" + out + "\n```\n", encoding="utf-8")
    (folder / "results.json").write_text(json.dumps({"words": size, "rounds": by_round, "clips": changed, "rows": rows}, indent=1), encoding="utf-8")
    return by_round, words


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("command", choices=["run", "check", "probe", "score", "clips", "rehearse"])
    p.add_argument("--rounds", type=int, default=ROUNDS)
    p.add_argument("--fresh", action="store_true", help="start over (the old results are kept under another name)")
    args = p.parse_args()
    rehearsal = args.command == "rehearse"
    folder = folder_for(rehearsal)
    if args.command == "clips":
        clips = load_clips()
        for name, _, _, _, who in CLIPS:
            print(f"{name:8s} speaker {who}  {len(clips[name]) / SR:5.1f} s")
        print(f"{len(clips)} clips, {len({c[4] for c in CLIPS})} speakers, {sum(map(len, clips.values())) / SR / 60:.1f} minutes")
        return
    if args.command == "score":
        report(folder, load_clips(), Reader(), load_state(folder))
        return
    if args.fresh and folder.exists():
        folder.rename(folder.with_name(f"{folder.name}-until-{time.strftime('%Y-%m-%d-%H%M%S')}"))
    phone = MadeUpRoom(helps={"UNPROCESSED": 6, "MIC": 0, "CAMCORDER": 0, "VOICE_COMMUNICATION": -4}) if rehearsal else Phone()
    try:
        if args.command == "probe":
            phone.ready()
            probe = phone.prepare()
            print(json.dumps(probe, indent=1))
            choose_settings(probe)
            return
        run(args, phone, folder, rehearsal)
    except (Stop, devfiles.PhoneError, subprocess.TimeoutExpired) as e:
        sys.exit(f"STOPPED: {e}\nWhat's recorded is kept; the same command goes on from there.")
    except KeyboardInterrupt:
        sys.exit("\nStopped. The same command goes on from there.")
    finally:
        phone.close()


if __name__ == "__main__":
    main()
