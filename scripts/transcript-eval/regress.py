#!/usr/bin/env python3
"""Does a variant change anything on the clean speech-test clips? (the "break nothing elsewhere" check, decision 509)

  python -I scripts/transcript-eval/regress.py <variant> [<variant> ...]

speech-test/ has no hand-made reference, only clean clips (Common Voice Hindi sentences, the PC test's Hindi and
Hinglish recordings). So this compares each variant's words with base's on every clip, read-only, and lists the
clips where they differ, for a person to judge. Clean read speech should come out the same; a variant that changes
it a lot is suspect even if it helps the car recording. Writes nothing into speech-test/; prints counts and words.
"""
import subprocess
import sys
import tempfile
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import replay  # noqa: E402
from build import read_wav  # noqa: E402

CLIPS = sorted((replay.SPEECH_TEST / "phone-test" / "audio").glob("*.wav")) + sorted((replay.SPEECH_TEST / "samples").glob("common_voice_hi_*.mp3"))


def load(path: Path):
    if path.suffix == ".wav":
        try:
            return read_wav(path)
        except AssertionError:
            pass
    with tempfile.TemporaryDirectory() as d:
        out = Path(d) / "x.wav"
        subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-ac", "1", "-ar", "16000", "-sample_fmt", "s16", str(out)], check=True)
        return read_wav(out)


def transcribe(audio, v, recs):
    audio = replay.preprocess(audio, v.get("pre"))
    vad_audio = audio
    if "denoise" in v:  # same as replay.run, without the cache
        clean = replay.denoise(audio, v["denoise"])
        if v.get("mix"):
            clean = ((1 - v["mix"]) * clean + v["mix"] * audio).astype(np.float32)
        vad_audio = clean if v.get("dn_vad", True) else audio
        audio = clean if v.get("dn_asr", True) else audio
    pieces = replay.vad_pieces(vad_audio, dict(replay.PHONE_VAD, **v.get("vad", {})))
    if "merge" in v:
        pieces = replay.merge_short(pieces, *v["merge"])
    kind = v.get("rec", "sherpa")
    if kind not in recs:
        recs[kind] = {"sherpa": replay.Sherpa, "ctc": lambda: replay.Ctc(v.get("blank", 0.0)), "whisper": replay.Whisper}[kind]()
    rec = recs[kind]
    if kind == "ctc":
        rec.blank = v.get("blank", 0.0)
    pad, ctx = v.get("pad", 0.0), v.get("context", 0.0)
    words = []
    for s, e in pieces:
        a, b = max(0.0, s - pad - ctx), min(len(audio) / replay.SR, e + pad + ctx)
        ws = rec.words(replay.apply_gain(audio[int(a * replay.SR):int(b * replay.SR)], v.get("gain")))
        words += [w["w"] for w in ws if not ctx or s - pad <= a + w["t"] < e + pad]
    return words


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    import difflib
    recs = {}
    audio = {c.name: load(c) for c in CLIPS}
    base = {n: transcribe(a, {}, recs) for n, a in audio.items()}
    total = sum(len(w) for w in base.values())
    for name in sys.argv[1:]:
        v = replay.VARIANTS[name]
        changed = 0
        lines = []
        for n, a in audio.items():
            mine = transcribe(a, v, recs)
            sm = difflib.SequenceMatcher(a=base[n], b=mine, autojunk=False)
            diff = len(base[n]) - sum(b.size for b in sm.get_matching_blocks())
            diff = max(diff, len(mine) - sum(b.size for b in sm.get_matching_blocks()))
            changed += diff
            if diff:
                lines.append(f"  {n}: {diff} words differ\n    base: {' '.join(base[n])[:300]}\n    {name}: {' '.join(mine)[:300]}")
        print(f"{name}: {changed} of {total} words differ from base on {len(CLIPS)} clean clips")
        print("\n".join(lines))


if __name__ == "__main__":
    main()
