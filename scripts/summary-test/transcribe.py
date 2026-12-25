"""What Trace itself would write for the 36 phone calls of the summary test: its words, its mistakes, its speakers.

    PY=C:/Users/Shubham/Desktop/second/speech-test/.venv/Scripts/python.exe            (Git Bash, in the repo's top folder)
    scripts/heavy.sh 2 $PY -I scripts/summary-test/transcribe.py > <file> 2>&1         every call that has no result yet
    scripts/heavy.sh 2 $PY -I scripts/summary-test/transcribe.py 02 16 > <file> 2>&1   these calls, also if they have one
    TRACE_IC=<model folder> scripts/heavy.sh 2 $PY -I scripts/summary-test/transcribe.py > <file> 2>&1   with another speech model

Writes to local-audio/summary-test-2026-12-25/; with another model, its folder's name comes behind (trace-clean-<name>/ and so on):
  trace-clean/NN.txt   both sides of the call in one recording; the lines as the summary gets them, "[mm:ss] Speaker 1: ..."
  trace-table/NN.txt   the same recording as if from a phone on a table: harder.py's echo and noise, as in evaluate.py
  trace-scores.tsv     per call and version: wrong words, words under the right person, speakers found. A stopped run goes on after it.
  trace-voices/        who speaks when, kept for the next speech model: all calls take 25 minutes the first time, then 10.

This is today's app, not a better one. Imported: replay.py "base" (cutting and words), the speaker rules of the voiceprint bake-off,
evaluate.py's clean-up and comparison. Ported, because there was no Python for it: here the order of steps in
ConversationTranscriber.transcribe and SpeakerLabels.merge, in hindi_text.py HindiText.format. The speaker thresholds are read out of
the app's Kotlin files; the other limits are fixed here or in those scripts, so look there too when the app changes.
"""
import ast
import json
import os
import re
import sys
import time
import zlib
from collections import Counter
from functools import lru_cache
from multiprocessing import Pool
from pathlib import Path
from statistics import median

import numpy as np
import sherpa_onnx as so

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "scripts" / p) for p in ("summary-test", "public-hindi", "transcript-eval", "voiceprint-bakeoff")]
import replay  # noqa: E402
from evaluate import align, words  # noqa: E402
from harder import SR, Sounds, apply, load  # noqa: E402
from hindi_text import tidy  # noqa: E402
from label import UNK, label  # noqa: E402

JOBS = 2  # recordings at a time, 0.9 GB each
SET = ROOT / "local-audio/summary-test-2026-12-25"
SOUND = replay.SPEECH_TEST.parent / "local-audio/public-hindi/unpacked"  # only in the main checkout
NAME = "-" + replay.IC.name if "TRACE_IC" in os.environ else ""
KOTLIN = "".join((ROOT / f"speech/src/main/kotlin/app/trace/speech/{f}.kt").read_text(encoding="utf-8")
                 for f in ("ConversationTranscriber", "SpeakerLabels"))


def number(name):
    """One of the app's settings, by its name in the Kotlin code."""
    return float(re.search(rf"\b{name} = ([\d.]+)", KOTLIN).group(1))


def borrow(path, *names):
    """Functions of a script that can't be imported, because it starts working at once."""
    tree, scope = ast.parse(path.read_text(encoding="utf-8")), {}
    tree.body = [n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name in names]
    exec(compile(tree, str(path), "exec"), scope)
    return [scope[n] for n in names]


most_overlap, nearest, split = borrow(ROOT / "scripts/voiceprint-bakeoff/extract.py", "most_overlap", "nearest", "split")


class Voices:
    """The two speaker models, loaded with the app's settings."""

    def __init__(self):
        far, on, off = self.settings = [number(n) for n in ("DIARIZATION_THRESHOLD", "minDurationOn", "minDurationOff")]
        model = str(replay.MODELS / "speaker-embedding/campplus_en_voxceleb.onnx")
        pyannote = so.OfflineSpeakerSegmentationPyannoteModelConfig(model=str(replay.MODELS / "speaker-segmentation/model.onnx"))
        self.diarizer = so.OfflineSpeakerDiarization(so.OfflineSpeakerDiarizationConfig(
            segmentation=so.OfflineSpeakerSegmentationModelConfig(pyannote=pyannote, num_threads=replay.THREADS),
            embedding=so.SpeakerEmbeddingExtractorConfig(model=model, num_threads=replay.THREADS),
            clustering=so.FastClusteringConfig(num_clusters=-1, threshold=far), min_duration_on=on, min_duration_off=off))
        self.extractor = so.SpeakerEmbeddingExtractor(so.SpeakerEmbeddingExtractorConfig(model=model, num_threads=2))

    def turns(self, x):
        """[(start, end, (window, speaker))]. Kept in a file named after the sound and the settings, so a change of either is noticed."""
        file = SET / f"trace-voices/{zlib.crc32(x.tobytes() + str(self.settings).encode()):08x}.json"
        if not file.exists():
            file.parent.mkdir(exist_ok=True)
            file.write_text(json.dumps([(t.start, t.end, t.speaker) for t in self.diarizer.process(x).sort_by_start_time()]))
        return [(s, e, (0, who)) for s, e, who in json.loads(file.read_text())]

    def voiceprint(self, x):
        s = self.extractor.create_stream()
        s.accept_waveform(SR, x)
        s.input_finished()
        return np.array(self.extractor.compute(s), np.float32) if len(x) >= SR // 2 and self.extractor.is_ready(s) else None


def transcribe(x, rec, voices, cut=None, ready=None):
    """The lines of one recording: [start, end, speaker, pieces], a piece being [(time, word)]. No enrolled voice, so nobody is "Me".
    cut(x, turns): another way to cut the recording, for cuts.py: [(start, end)], or (start, end, n): nothing is written if it gives fewer than n words.
    ready: pieces heard elsewhere (twice.py), (start, end, speaker, words): only named and joined to lines here."""
    assert len(x) <= SR * number("WINDOW_SECONDS"), "longer than one of the app's windows"
    turns, prints, first, pieces = voices.turns(x), {}, {}, []
    for who in dict.fromkeys(t[2] for t in turns):  # each speaker's voiceprint, from their longest turns
        theirs, sound, total = sorted((t for t in turns if t[2] == who), key=lambda t: t[0] - t[1]), [], 0.0
        for s, e, _ in theirs:
            if total < number("VOICEPRINT_SECONDS"):
                sound.append(x[int(s * SR): int(e * SR)])
            total += e - s
        sound, first[who] = np.concatenate(sound), min(t[0] for t in theirs)
        if len(sound) >= SR and (v := voices.voiceprint(sound)) is not None:
            prints[who] = v
    hear = lambda a, b: [(a + w["t"], w["w"]) for w in rec.words(x[round(a * SR): round(b * SR)])]
    for n, (s, e, *least) in enumerate(() if ready is not None else cut(x, turns) if cut else replay.vad_pieces(x, replay.PHONE_VAD)):
        heard, runs = hear(s, e), split(s, e, turns, number("MIN_SPEAKER_RUN"))
        if least and len(heard) < least[0]:
            continue
        if len(runs) > 1:  # several speakers in this piece: each word goes to the stretch it starts in
            shares = [[] for _ in runs]
            for t, w in heard:
                shares[max(i for i, r in enumerate(runs) if i == 0 or r[0] <= t)].append((t, w))
            pieces += [(*r, ws) for r, ws in zip(runs, shares if heard else [hear(r[0], r[1]) for r in runs]) if ws]
        elif heard:
            who = most_overlap(s, e, sorted(turns, key=lambda t: t[2]))  # two talk all through it: the lower number, as in Kotlin
            if who is None and e - s >= 1.0 and (v := voices.voiceprint(x[round(s * SR): round(e * SR)])) is not None:
                who = (0, 100_000 + n)  # nobody was found here: a voice of its own, for the linking to place
                prints[who], first[who] = v, s
            pieces.append((s, e, who or nearest(s, e, turns), heard))
    pieces = pieces if ready is None else [tuple(p) for p in ready]
    limits = [number(t + "_THRESHOLD") for t in ("LINK", "SAME_PERSON", "ME", "FOLD")]
    named = label(dict(prints=prints, first=first, pieces=[p[:3] for p in pieces]), None, *limits)["segs"]
    lines = []
    for (s, e, who), (*_, heard) in sorted(zip(named, pieces), key=lambda p: p[0][0]):  # SpeakerLabels.merge
        if lines and lines[-1][2] == who and s - lines[-1][1] <= 1.5 and e - lines[-1][0] <= 60.0:
            lines[-1][1] = max(lines[-1][1], e)
            lines[-1][3].append(heard)
        else:
            lines.append([s, e, who, [heard]])
    return lines


def said(call):
    """The true words of both sides in the order they were spoken: (time, side, word). Only stretches have times; times.py found those of the
    words. Where it couldn't (unclear speech), a stretch's words are spread evenly over it."""
    ref = []
    for side in (0, 1):
        exact = {(s, e): ws for s, e, _, ws in json.loads((SOUND.parent / "word-times" / f"{call}_{side}.json").read_text(encoding="utf-8"))}
        for p in json.loads((SOUND / "train-v5" / f"{call}_{side}.json").read_text(encoding="utf-8"))["normalized"]:
            s, e = float(p["start"]), float(p["end"])
            ws = [k for _, k in words(re.sub(r"[<,][a-z_ -]+[>\]]", " ", p["text"]))]  # two marks are mistyped, see make_true.py
            timed = [(a, side, k) for w, a, _ in exact.get((s, e)) or [] for _, k in words(w)]
            ref += timed if [k for *_, k in timed] == ws else [(s + (e - s) * i / len(ws), side, k) for i, k in enumerate(ws)]
    return sorted(ref, key=lambda r: r[0])


def count(call, lines, cuts=()):
    """What became of the true words: true (all), same, spelling, wrong, dropped, extra; unheard: dropped and outside all `cuts`;
    compared: a word of Trace stands against them; right: of these, under the right person."""
    ref, hyp = said(call), [(who, k) for _, _, who, pieces in lines for p in pieces for _, w in p for _, k in words(w)]
    ops = align([r[2] for r in ref], [h[1] for h in hyp])
    pairs = Counter((hyp[j][0], ref[i][1]) for _, i, j in ops if i is not None and j is not None)
    people = {line[2] for line in lines} - {UNK} | {None}
    n = Counter(o for o, _, _ in ops)
    n["unheard"] = sum(o == "dropped" and not any(s - 0.3 <= ref[i][0] <= e + 0.3 for s, e, *_ in cuts) for o, i, _ in ops)
    n["right"] = max(pairs[a, 0] + pairs[b, 1] for a in people for b in people if a != b or a is None)  # one label per side
    return n | Counter(true=len(ref), compared=pairs.total())


def score(call, lines):
    """(wrong words in %, words under the right person in %, speakers found)"""
    n = count(call, lines)
    return 100 * (n["true"] - n["same"] + n["extra"]) / n["true"], 100 * n["right"] / max(1, n["compared"]), len({line[2] for line in lines} - {UNK})


@lru_cache
def models():
    rec = replay.Ctc if (replay.IC / "joiner.onnx").exists() else replay.Sherpa  # a model with the second decoder (950) needs our own
    return rec(), Voices(), Sounds(SOUND / "rirs")


def recording(call, version):
    x = load(SOUND / "train-v5" / f"{call}_0.wav") + load(SOUND / "train-v5" / f"{call}_1.wav")  # one clock, their own levels
    if (peak := np.abs(x).max()) >= 1:
        x = (np.round(x * (0.99 / peak) * 32768) / 32768).astype(np.float32)
    return x if version == "clean" else apply(x, version, call, models()[2])


def one(job):
    """One call in one version, from the sound to its row in the table."""
    began, (nr, call, half, version) = time.time(), job
    lines, text = transcribe(recording(call, version), *models()[:2]), ""
    for s, _, who, pieces in lines:  # as ConversationSummaryText.turns
        minutes, seconds = divmod(int(round(s, 3)), 60)
        text += f"[{minutes:02d}:{seconds:02d}] {'Someone' if who == UNK else f'Speaker {who}'}: {tidy(' '.join(w for _, w in p) for p in pieces)}\n"
    file = SET / f"trace-{version}{NAME}" / f"{nr}.txt"
    file.parent.mkdir(exist_ok=True)
    file.write_text(text, encoding="utf-8", newline="\n")
    wrong, right, found = score(call, lines)
    return [nr, half, version, f"{wrong:.1f}", f"{right:.1f}", str(found)], time.time() - began


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    calls = [line.split("\t")[:3] for line in (SET / "split.tsv").read_text(encoding="utf-8").splitlines()[1:]]
    file, rows = SET / f"trace-scores{NAME}.tsv", {}
    if file.exists():
        rows = {(r[0], r[2]): r for r in (line.split("\t") for line in file.read_text(encoding="utf-8").splitlines()[1:])}
    todo = [(*c, v) for c in calls for v in ("clean", "table") if (c[0] in sys.argv[1:] if sys.argv[1:] else (c[0], v) not in rows)]
    with Pool(JOBS) as pool:
        for row, seconds in pool.imap_unordered(one, todo):
            rows[row[0], row[2]] = row
            table = [["call", "half", "version", "wrong_words_%", "right_side_%", "speakers"]] + [rows[k] for k in sorted(rows)]
            file.write_text("".join("\t".join(r) + "\n" for r in table), encoding="utf-8", newline="\n")
            print(*row, f"{seconds:.0f} s", flush=True)
    print("| half | version | calls | wrong words: median (range) | right side: median (range) | speakers found: calls |\n" + "|---" * 6 + "|")
    for half, version in ((h, v) for h in ("practice", "locked") for v in ("clean", "table")):
        r = [r for r in rows.values() if r[1:3] == [half, version]]
        cell = lambda i: "{:.1f} % ({:.1f}-{:.1f})".format(*(f(float(x[i]) for x in r) for f in (median, min, max))) if r else "-"
        print(f"| {half} | {version} | {len(r)} | {cell(3)} | {cell(4)} | {dict(sorted(Counter(x[5] for x in r).items()))} |")


if __name__ == "__main__":
    main()
