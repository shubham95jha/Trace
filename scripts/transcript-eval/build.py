#!/usr/bin/env python3
"""Ground truth for Hindi transcripts, from your corrections in Trace dev (decision 500).

Every line you corrected in a conversation ("Correct", decision 162) is a stretch of audio with the words and the
speaker you say are right. This script turns one conversation into an eval set that the other scripts in this folder
replay and score. Nothing on the phone is changed, and it only reads a COPY of a database backup.

  python scripts/transcript-eval/build.py list  --db local-audio/trace-dev-db-backup-2026-12-15-before-v12
  python scripts/transcript-eval/build.py build --db <backup dir> --note 12 --audio local-audio/family-2026-12-05.m4a \
        --name car-2026-12-05 --from 00:00 --to 07:00

  --audio  the recording: the phone's own WAV (best: identical input) or the file you imported (m4a etc.). A
           non-WAV file is decoded with ffmpeg and resampled to 16 kHz exactly as Trace's importer does it
           (AudioDecoder + Resampler: 63-tap windowed-sinc low-pass, then linear interpolation, float32 maths),
           then shifted by the few ms that make the phone's voice-detector cuts reappear (ffmpeg and the phone's
           decoder trim the AAC start differently; for the car recording 320 samples = 20 ms).
  --from/--to  the stretch you went through line by line. Lines you left alone in it count as right, so give only
           a stretch you checked. Default: the whole conversation (for the true-transcript recordings, decision 481).

Writes local-audio/transcript-eval/<name>/ (PRIVATE, gitignored):
  audio.wav            16 kHz mono 16-bit, what the replays read
  lines.json           every line: times, the model's words, your words, speaker before/after, corrected by whom
  reference.md         the checked stretch: your correction where you made one, otherwise the line as shown,
                       with your speaker (the same rule as scripts/corrections-export.py, decision 170)
  reference-yours.md   only the lines YOU corrected, anywhere in the recording (each is certainly checked)
  phone.md             what the phone's model wrote, every line (today's pipeline, as it ran on the phone)
  meta.json            where it came from

When new conversations are corrected: pull a fresh backup (the coordinator's job), then `list` and `build` again with
the new note id and its WAV. `pull-audio` copies a conversation's WAV off the phone, read-only (adb run-as cat):
only run it when it's agreed that this session may touch the phone.
Standard library + numpy (the speech-test venv has both); ffmpeg on PATH for non-WAV audio.
"""
import argparse
import datetime
import hashlib
import json
import os
import shutil
import sqlite3
import subprocess
import sys
import wave
from pathlib import Path

import numpy as np

REPO = Path(__file__).resolve().parents[2]
LOCAL = REPO / "local-audio"
if not LOCAL.exists():  # a worktree: the private folder lives in the main checkout
    for parent in REPO.parents:
        if (parent / "local-audio").exists():
            LOCAL = parent / "local-audio"
            break
EVAL_DIR = LOCAL / "transcript-eval"
PACKAGE = "app.trace.android.debug"  # Trace dev only, never the real Trace
BY_YOU, BY_FIX_LIST = 1, 2
SR = 16000


# ---------- the phone's importer, in numpy (app/.../conversation/AudioDecoder.kt + Resampler.kt) ----------

def low_pass(cutoff: float, count: int) -> np.ndarray:
    """Resampler.lowPass: Hamming-windowed sinc, taps summing to 1, computed in double then stored as float."""
    m = (count - 1) / 2.0
    k = np.arange(count, dtype=np.float64)
    x = k - m
    with np.errstate(invalid="ignore", divide="ignore"):
        sinc = np.where(x == 0.0, 2 * cutoff, np.sin(2 * np.pi * cutoff * x) / (np.pi * x))
    raw = sinc * (0.54 - 0.46 * np.cos(2 * np.pi * k / (count - 1)))
    return (raw / raw.sum()).astype(np.float32)


def phone_resample(mono: np.ndarray, in_rate: int) -> np.ndarray:
    """Resampler.process over the whole stream: float32 FIR (acc += tap*x, tap by tap), then linear interpolation."""
    x = mono.astype(np.float32)
    if in_rate == SR:
        return x
    taps = low_pass(0.45 * SR / in_rate, 63) if in_rate > SR else np.array([1.0], np.float32)
    step = in_rate / SR
    n = len(x)
    padded = np.concatenate([np.zeros(len(taps) - 1, np.float32), x])
    if float(step).is_integer():  # 48 kHz -> 16 kHz: every 3rd filtered sample, frac is 0
        s = int(step)
        count = (n - 1) // s + 1
        while (count - 1) * s + 1 > n - 1 and count > 0:  # the loop stops when i + 1 > n - 1
            count -= 1
        idx = np.arange(count) * s
        acc = np.zeros(count, np.float32)
        for k, tap in enumerate(taps):
            acc = acc + tap * padded[idx + len(taps) - 1 - k]
        return acc
    filtered = np.zeros(n, np.float32)
    for k, tap in enumerate(taps):
        filtered = filtered + tap * padded[len(taps) - 1 - k:len(taps) - 1 - k + n]
    pos = np.arange(int((n - 1) / step) + 1, dtype=np.float64) * step
    i = np.floor(pos).astype(np.int64)
    keep = i + 1 <= n - 1
    i, frac = i[keep], (pos[keep] - i[keep]).astype(np.float32)
    a, b = filtered[i], filtered[i + 1]
    return a + (b - a) * frac


def to_shorts(x: np.ndarray) -> np.ndarray:
    """Resampler.toShorts: * 32767, clipped, truncated toward zero."""
    return np.trunc(np.clip(x.astype(np.float32) * np.float32(32767.0), -32768, 32767)).astype(np.int16)


def decode_like_phone(src: Path, dst: Path):
    """Any audio file -> 16 kHz mono 16-bit WAV, the way Trace's importer makes it (decoder output as 16-bit PCM)."""
    probe = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries",
                            "stream=sample_rate,channels", "-of", "json", str(src)], capture_output=True, text=True, check=True)
    st = json.loads(probe.stdout)["streams"][0]
    rate, channels = int(st["sample_rate"]), int(st["channels"])
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(src), "-map", "0:a:0", "-f", "s16le", "-acodec", "pcm_s16le", "-"],
                         capture_output=True, check=True).stdout
    pcm = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / np.float32(32768.0)
    frames = pcm.reshape(-1, channels)
    mono = frames[:, 0].copy()
    for c in range(1, channels):
        mono = mono + frames[:, c]
    mono = mono / np.float32(channels) if channels > 1 else mono
    write_wav(dst, to_shorts(phone_resample(mono, rate)))
    return rate, channels


def shift_audio(shorts: np.ndarray, shift: int) -> np.ndarray:
    """Drops [shift] samples at the start (or adds silence if negative)."""
    return shorts[shift:] if shift >= 0 else np.concatenate([np.zeros(-shift, np.int16), shorts])


def find_shift(wav: Path, lines, seconds=420.0):
    """The start offset (16 kHz samples) at which the phone's voice-detector cuts reappear on this decode.

    An imported file decoded by ffmpeg can start a few ms off the phone's own decoder (AAC priming samples are
    trimmed differently). The phone's line starts and ends are its voice detector's cuts, so the offset where the most
    of them reappear (within 2 ms) is the phone's alignment. Coarse search over +-2048 samples, then a fine one.
    """
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import replay
    audio = read_wav(wav)[:int(seconds * SR) + 4096]
    ls = np.array([l["startMs"] / 1000 for l in lines if l["startMs"] < (seconds - 20) * 1000])
    le = np.array([l["endMs"] / 1000 for l in lines if l["startMs"] < (seconds - 20) * 1000])

    def hits(shift):
        x = audio[shift:] if shift >= 0 else np.concatenate([np.zeros(-shift, np.float32), audio])
        p = replay.vad_pieces(x[:int(seconds * SR)], replay.PHONE_VAD)
        if not p:
            return 0
        ps = np.array([a for a, _ in p]); pe = np.array([b for _, b in p])
        return int(sum(np.min(np.abs(ps - s)) < 0.002 for s in ls) + sum(np.min(np.abs(pe - e)) < 0.002 for e in le))
    coarse = max(range(-2048, 2049, 64), key=hits)
    best = max(range(coarse - 60, coarse + 61, 4), key=hits)
    return best, hits(best), 2 * len(ls)


def write_wav(path: Path, shorts: np.ndarray):
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(shorts.tobytes())


def read_wav(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as w:
        assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (SR, 1, 2), f"{path}: need 16 kHz mono 16-bit"
        return np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768.0


# ---------- database ----------

def connect(db_dir: Path):
    """A working copy of the backup (opening a WAL database writes to it; the backup stays as it was)."""
    work = EVAL_DIR / "_db-work"
    work.mkdir(parents=True, exist_ok=True)
    for name in ("trace.db", "trace.db-wal", "trace.db-shm"):
        (work / name).unlink(missing_ok=True)
        if (db_dir / name).exists():
            shutil.copyfile(db_dir / name, work / name)
    if not (work / "trace.db").exists():
        sys.exit(f"No trace.db in {db_dir}")
    con = sqlite3.connect(work / "trace.db")
    con.row_factory = sqlite3.Row
    cols = {r["name"] for r in con.execute("PRAGMA table_info(conversation_segments)")}
    if "correctedText" not in cols:
        sys.exit("This database is from before version 8: no corrections.")
    return con


def clock(ms):
    s = max(0, int(ms)) // 1000
    h, m, s = s // 3600, s % 3600 // 60, s % 60
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m:02d}:{s:02d}"


def parse_clock(text):
    seconds = 0
    for p in text.split(":"):
        seconds = seconds * 60 + int(p)
    return seconds * 1000


def label(speaker):
    return "Me" if speaker == 0 else "?" if speaker is None or speaker < 0 else f"Speaker {speaker}"


def one_line(text):
    return " ".join((text or "").split())


def list_notes(args):
    con = connect(Path(args.db))
    rows = con.execute("""
        SELECT n.id, n.createdAt, n.audioDurationMs, n.audioFile, n.language, COUNT(s.id) AS lines,
               SUM(s.correctedBy = ?) AS yours, SUM(s.correctedBy = ?) AS fixed,
               MAX(CASE WHEN s.correctedBy = ? THEN s.startMs END) AS furthest
        FROM notes n LEFT JOIN conversation_segments s ON s.noteId = n.id
        WHERE n.type = 'CONVERSATION' GROUP BY n.id ORDER BY n.createdAt DESC""", (BY_YOU, BY_FIX_LIST, BY_YOU)).fetchall()
    print(f"{'id':>5}  {'recorded':<16}  {'length':>8}  {'lines':>5}  {'yours':>5}  {'fixed':>5}  {'furthest':>8}  audio file")
    for r in rows:
        when = datetime.datetime.fromtimestamp(r["createdAt"] / 1000).strftime("%Y-%m-%d %H:%M")
        print(f"{r['id']:>5}  {when:<16}  {clock(r['audioDurationMs'] or 0):>8}  {r['lines']:>5}  {r['yours'] or 0:>5}  "
              f"{r['fixed'] or 0:>5}  {clock(r['furthest']) if r['furthest'] is not None else '-':>8}  {r['audioFile'] or ''}"
              f"{'  (' + r['language'] + ')' if r['language'] else ''}")
    return 0


def pull_audio(args):
    """Copies one conversation's WAV off the phone (read-only). Only when this session may use the phone."""
    con = connect(Path(args.db))
    row = con.execute("SELECT audioFile FROM notes WHERE id = ?", (args.note,)).fetchone()
    if not row or not row["audioFile"]:
        sys.exit(f"Note {args.note} has no audio file")
    adb = Path(os.environ.get("LOCALAPPDATA", "")) / "Android" / "Sdk" / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ, MSYS_NO_PATHCONV="1")
    with open(out, "wb") as f:
        r = subprocess.run([str(adb) if adb.exists() else "adb", "exec-out", "run-as", PACKAGE, "cat", f"files/voice/{row['audioFile']}"],
                           stdout=f, stderr=subprocess.PIPE, env=env)
    if r.returncode != 0 or out.stat().st_size < 1000:
        sys.exit(f"Couldn't read files/voice/{row['audioFile']}: {r.stderr[:200]!r}")
    print(f"{row['audioFile']}: {out.stat().st_size:,} bytes -> {out}")
    return 0


def build(args):
    con = connect(Path(args.db))
    note = con.execute("SELECT * FROM notes WHERE id = ?", (args.note,)).fetchone()
    if not note:
        sys.exit(f"No note {args.note}")
    segs = con.execute("SELECT * FROM conversation_segments WHERE noteId = ? ORDER BY startMs", (args.note,)).fetchall()
    if not segs:
        sys.exit(f"Note {args.note} has no transcript lines")
    start = parse_clock(args.start)
    end = parse_clock(args.end) if args.end else (note["audioDurationMs"] or segs[-1]["endMs"]) + 1
    out = EVAL_DIR / args.name
    out.mkdir(parents=True, exist_ok=True)

    lines = []
    for s in segs:
        your_speaker = s["correctedSpeaker"] if "correctedSpeaker" in s.keys() and s["correctedSpeaker"] is not None else s["speaker"]
        lines.append({
            "startMs": s["startMs"], "endMs": s["endMs"],
            "model": one_line(s["text"]),
            "corrected": one_line(s["correctedText"]) if s["correctedText"] else None,
            "correctedBy": {BY_YOU: "you", BY_FIX_LIST: "fix list"}.get(s["correctedBy"]),
            "speaker": label(s["speaker"]), "yourSpeaker": label(your_speaker),
            "checked": start <= s["startMs"] < end,
        })
    (out / "lines.json").write_text(json.dumps(lines, ensure_ascii=False, indent=1), encoding="utf-8")

    def md(rows, text_of, speaker_of):
        return "".join(f"[{clock(r['startMs'])}] {speaker_of(r)}: {text_of(r)}\n" for r in rows)

    checked = [r for r in lines if r["checked"]]
    yours = [r for r in lines if r["correctedBy"] == "you"]
    (out / "reference.md").write_text(md(checked, lambda r: r["corrected"] or r["model"], lambda r: r["yourSpeaker"]), encoding="utf-8")
    (out / "reference-yours.md").write_text(md(yours, lambda r: r["corrected"], lambda r: r["yourSpeaker"]), encoding="utf-8")
    (out / "phone.md").write_text(md(lines, lambda r: r["model"], lambda r: r["speaker"]), encoding="utf-8")

    audio = Path(args.audio)
    wav = out / "audio.wav"
    shift = 0
    if audio.suffix.lower() == ".wav":
        shutil.copyfile(audio, wav)
        read_wav(wav)  # checks the format
        how = "copied (the phone's WAV)"
    else:
        rate, ch = decode_like_phone(audio, wav)
        how = f"decoded with ffmpeg ({rate} Hz, {ch} ch) and resampled like Trace's importer"
        if not args.no_align:
            shift, hit, total = find_shift(wav, lines)
            with wave.open(str(wav), "rb") as w:
                shorts = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16)
            write_wav(wav, shift_audio(shorts, shift))
            how += f"; shifted {shift} samples ({shift / 16:.1f} ms) to the phone's timing ({hit} of {total} cuts match)"
    seconds = os.path.getsize(wav) / 2 / SR
    meta = {
        "note": args.note, "db": str(Path(args.db).resolve()), "audioSource": str(audio.resolve()), "audio": how,
        "audioSeconds": round(seconds, 2), "shiftSamples": shift, "phoneAudioMs": note["audioDurationMs"], "audioFile": note["audioFile"],
        "range": [clock(start), clock(end)], "lines": len(lines), "checkedLines": len(checked),
        "checkedCorrectedByYou": sum(1 for r in checked if r["correctedBy"] == "you"),
        "linesCorrectedByYou": len(yours), "builtAt": datetime.datetime.now().isoformat(timespec="seconds"),
        "audioSha256": hashlib.sha256(wav.read_bytes()).hexdigest(),
    }
    (out / "meta.json").write_text(json.dumps(meta, indent=1), encoding="utf-8")
    words = lambda rows, f: sum(len(f(r).split()) for r in rows)
    print(f"{args.name}: {len(lines)} lines, {len(checked)} in {clock(start)}-{clock(end)} "
          f"({meta['checkedCorrectedByYou']} corrected by you, ~{words(checked, lambda r: r['corrected'] or r['model'])} words); "
          f"{len(yours)} lines corrected by you in the whole recording (~{words(yours, lambda r: r['corrected'])} words).")
    print(f"audio: {how}, {seconds:.1f} s (phone: {(note['audioDurationMs'] or 0) / 1000:.1f} s) -> {out}")
    return 0


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("list"); a.add_argument("--db", required=True); a.set_defaults(run=list_notes)
    a = sub.add_parser("pull-audio"); a.add_argument("--db", required=True); a.add_argument("--note", type=int, required=True)
    a.add_argument("--out", required=True); a.set_defaults(run=pull_audio)
    a = sub.add_parser("build"); a.add_argument("--db", required=True); a.add_argument("--note", type=int, required=True)
    a.add_argument("--audio", required=True); a.add_argument("--name", required=True)
    a.add_argument("--from", dest="start", default="00:00"); a.add_argument("--to", dest="end", default=None)
    a.add_argument("--no-align", action="store_true", help="don't search the start offset (non-WAV audio only)")
    a.set_defaults(run=build)
    a = sub.add_parser("audio", help="decode one file like Trace's importer"); a.add_argument("src"); a.add_argument("dst")
    a.set_defaults(run=lambda x: print(decode_like_phone(Path(x.src), Path(x.dst))) or 0)
    args = p.parse_args()
    return args.run(args)


if __name__ == "__main__":
    sys.exit(main())
