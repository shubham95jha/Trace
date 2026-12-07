"""Gap audio and segmentation variants for the car conversation, 00:00-07:00 (task from the night lead, decisions 250+).

Run with the speech-test venv (read-only models), from the repo root:
  ../speech-test/.venv/Scripts/python.exe -I scripts/gap-audio.py local-audio/family-2026-12-05.m4a <trace.db copy dir> local-audio/gaps-<date>
then score each engine file with `transcript-score breakdown` (decision 245's same-word list). Measured in decision 250.
Writes engine files ("[mm:ss] Speaker: text") for tools/transcript-score into <out dir> (local-audio/, private).
Prints only counts and timings.
"""
import sqlite3, subprocess, sys, time
from pathlib import Path
import numpy as np
import sherpa_onnx

SR = 16000
HERE = Path(__file__).resolve().parent
MODELS = next(p / "speech-test" / "models" for p in HERE.parents if (p / "speech-test" / "models").exists())
audio_path, db_dir, out = Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3])
out.mkdir(parents=True, exist_ok=True)
END = 421.0  # the corrected stretch: lines starting before 7:00 (the last ends at 7:00.5)
WINDOW = 600.0  # the app runs the voice detector over 10-minute windows; window 0 is 0-600 s

raw = subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-t", str(WINDOW), "-i", str(audio_path),
                      "-f", "f32le", "-ac", "1", "-ar", str(SR), "-"], capture_output=True, check=True).stdout
audio = np.frombuffer(raw, dtype=np.float32).copy()

rec = sherpa_onnx.OfflineRecognizer.from_nemo_ctc(
    model=str(MODELS / "indicconformer-hi" / "model.int8.onnx"), tokens=str(MODELS / "indicconformer-hi" / "tokens.txt"),
    num_threads=4, decoding_method="greedy_search")


def recognize(a, b):
    a, b = max(0.0, a), min(len(audio) / SR, b)
    if b - a < 0.05:
        return ""
    s = rec.create_stream()
    s.accept_waveform(SR, audio[int(a * SR):int(b * SR)])
    rec.decode_stream(s)
    return s.result.text.strip()


def vad_pieces(threshold=0.5, min_silence=0.3, min_speech=0.25, max_speech=20.0, samples=None, offset=0.0):
    c = sherpa_onnx.VadModelConfig()
    c.silero_vad.model = str(MODELS / "vad" / "silero_vad.onnx")
    c.silero_vad.threshold = threshold
    c.silero_vad.min_silence_duration = min_silence
    c.silero_vad.min_speech_duration = min_speech
    c.silero_vad.max_speech_duration = max_speech
    c.sample_rate = SR
    vad = sherpa_onnx.VoiceActivityDetector(c, buffer_size_in_seconds=WINDOW + 60)
    x = audio if samples is None else samples
    out_, w = [], c.silero_vad.window_size
    for i in range(0, len(x), w):
        vad.accept_waveform(x[i:i + w])
        while not vad.empty():
            out_.append((offset + vad.front.start / SR, offset + (vad.front.start + len(vad.front.samples)) / SR)); vad.pop()
    vad.flush()
    while not vad.empty():
        out_.append((offset + vad.front.start / SR, offset + (vad.front.start + len(vad.front.samples)) / SR)); vad.pop()
    return out_


def clock(t):
    t = int(max(0, t)); return f"{t // 60:02d}:{t % 60:02d}"


def write(name, rows):
    rows = sorted([r for r in rows if r[2]], key=lambda r: r[0])
    (out / name).write_text("".join(f"[{clock(a)}] Speaker 1: {t}\n" for a, b, t in rows), encoding="utf-8")
    return sum(len(t.split()) for _, _, t in rows)


# --- Trace's lines (the phone's transcript the user corrected) and the gaps between them ---
con = sqlite3.connect(str(db_dir / "trace.db"))
lines = con.execute("select startMs/1000.0, endMs/1000.0, text from conversation_segments where noteId=12 and startMs < ? order by startMs",
                    (int(420 * 1000),)).fetchall()
gaps = [(0.0, lines[0][0])] + [(a[1], b[0]) for a, b in zip(lines, lines[1:])]
gaps = [(a, b) for a, b in gaps if b - a >= 0.3]
t0 = time.time()
gap_rows = [(a, b, recognize(a, b)) for a, b in gaps]
total_gap = sum(b - a for a, b in gaps)
with_words = [(a, b, t) for a, b, t in gap_rows if t]
# Speech or road noise: what share of the gap time the voice detector (at the app's 0.5 and a looser 0.3) calls speech.
def speech_share(threshold):
    s = 0.0
    for a, b in gaps:
        seg = audio[int(a * SR):int(b * SR)]
        if len(seg) < SR * 0.3: continue
        s += sum(e - st for st, e in vad_pieces(threshold=threshold, samples=seg, offset=a))
    return s
print(f"lines {len(lines)}, gaps >= 0.3 s: {len(gaps)} totalling {total_gap:.0f} s; with words: {len(with_words)} gaps, "
      f"{sum(b - a for a, b, _ in with_words):.0f} s, {sum(len(t.split()) for *_, t in with_words)} words ({time.time() - t0:.0f} s)")
print(f"voice detector calls speech in the gaps: {speech_share(0.5):.0f} s at 0.5, {speech_share(0.3):.0f} s at 0.3")
model_rows = [(a, b, t) for a, b, t in lines]
write("trace-lines.md", model_rows)
write("trace-plus-gaps.md", model_rows + gap_rows)
(out / "gaps.tsv").write_text("".join(f"{a:.2f}\t{b:.2f}\t{t}\n" for a, b, t in gap_rows), encoding="utf-8")

# --- PC replays of the app's cutting (voice detector -> pieces), with variants ---
def replay(name, pieces, pad=0.0, to_mid=False):
    pieces = [(a, b) for a, b in pieces if a < END]
    rows = []
    for i, (a, b) in enumerate(pieces):
        if to_mid:  # give the audio between two pieces to both halves: each piece reaches the midpoint
            a = (pieces[i - 1][1] + a) / 2 if i > 0 else max(0.0, a - 1.0)
            b = (b + pieces[i + 1][0]) / 2 if i + 1 < len(pieces) else b + 1.0
        rows.append((a, b, recognize(a - pad, b + pad)))
    n = write(f"pc-{name}.md", rows)
    covered = sum(b - a for a, b in pieces)
    print(f"{name:28s} {len(pieces):3d} pieces, {covered:5.0f} s of 0-7 min covered, {n} words")

t0 = time.time()
base = vad_pieces()
replay("base", base)
for p in (0.2, 0.3, 0.4):
    replay(f"pad{p}", base, pad=p)
replay("gap-to-nearest", base, to_mid=True)
replay("vad-th0.35", vad_pieces(threshold=0.35))
replay("vad-th0.35-pad0.3", vad_pieces(threshold=0.35), pad=0.3)
replay("vad-silence0.6", vad_pieces(min_silence=0.6))
replay("vad-speech0.1", vad_pieces(min_speech=0.1))
print(f"replays done in {time.time() - t0:.0f} s")
