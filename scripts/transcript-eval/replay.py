#!/usr/bin/env python3
"""Replays Conversation mode's Hindi transcription on the PC, with one change at a time (decisions 500-509).

  speech-test/.venv/Scripts/python.exe scripts/transcript-eval/replay.py <eval dir> <variant> [<variant> ...]
  speech-test/.venv/Scripts/python.exe scripts/transcript-eval/replay.py <eval dir> --list

"base" is today's pipeline exactly as the phone runs it (ConversationTranscriber + Voiceprints.vadConfig): Silero
VAD 0.5 / 0.3 s / 0.25 s / max 20 s over 10-minute windows, each piece recognised whole by IndicConformer with
sherpa-onnx greedy decoding, 4 threads. Speaker labels don't change the Hindi words (decision 220), so they're
skipped. Every other variant changes one thing (see VARIANTS). Then score with score.py.

Writes <eval dir>/runs/<variant>/:
  pieces.json       every piece: start, end, text, words with times (and scores, for the "ctc" recogniser)
  words.tsv         id, piece start (s), word        for reference.md (the checked stretch, by start time)
  words-yours.tsv   id, line start (s), word         for reference-yours.md: each word goes to the line you
                                                     corrected that holds its time (words elsewhere are left out)
Private (family speech): only under local-audio/.
"""
import json
import os
import sys
import time
from pathlib import Path

import numpy as np
import sherpa_onnx

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from build import read_wav  # noqa: E402

SR = 16000
WINDOW = 600.0
THREADS = 4
SPEECH_TEST = next(p / "speech-test" for p in HERE.parents if (p / "speech-test" / "models").exists())
MODELS = SPEECH_TEST / "models"
IC = Path(os.environ.get("TRACE_IC", MODELS / "indicconformer-hi"))  # another folder = a trained model (941)
SWIFT = MODELS / "hinglish-swift"
NEMOTRON = Path(os.environ.get("TRACE_NEMOTRON", SPEECH_TEST.parent / "local-models" / "nemotron-2026-12-16"
                                             / "sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11"))
QWEN3 = Path(os.environ.get("TRACE_QWEN3", SPEECH_TEST.parent / "local-models" / "qwen3-asr-2026-12-22"))
VAD = MODELS / "vad" / "silero_vad.onnx"

PHONE_VAD = dict(threshold=0.5, min_silence=0.3, min_speech=0.25, max_speech=20.0)

# One change each against "base". Keys: vad (overrides), pre (whole-audio filter before the VAD), gain (per piece,
# recognition only), pad / context / merge (cutting), rec ("sherpa" | "ctc" own decoder | "whisper"), blank (ctc only).
VARIANTS = {
    "base": {},
    # Noise floor: the same pipeline on audio with +-1 LSB of random noise (inaudible). Differences between these
    # and base are chance, not a real effect; a change must beat them clearly.
    "null-1": {"pre": "lsb:1"}, "null-2": {"pre": "lsb:2"}, "null-3": {"pre": "lsb:3"}, "null-4": {"pre": "lsb:4"},
    # (a) loudness
    "gain-rms-20": {"gain": "rms:-20"},          # every piece to -20 dBFS RMS (max +30 dB)
    "gain-quiet-only": {"gain": "quiet:-30:-20"},  # only pieces quieter than -30 dBFS, brought to -20
    "gain-peak": {"gain": "peak:-1"},            # every piece's peak to -1 dBFS
    "agc-0.5s": {"gain": "agc:0.5"},             # level within a piece, 0.5 s windows (quiet words come up)
    "agc-1s": {"gain": "agc:1.0"},
    "highpass-100": {"pre": "hp:100"},           # car rumble below 100 Hz removed (before the VAD too)
    "highpass-200": {"pre": "hp:200"},
    # (b) cutting
    "pad-0.1": {"pad": 0.1}, "pad-0.2": {"pad": 0.2},
    "context-0.5": {"context": 0.5}, "context-1": {"context": 1.0}, "context-2": {"context": 2.0},
    "merge-short-1s": {"merge": (1.0, 1.0)},     # pieces under 1 s join the nearer neighbour if the gap is <= 1 s
    "merge-short-2s": {"merge": (2.0, 1.0)},
    "merge-short-3s": {"merge": (3.0, 1.5)},
    "min-speech-0.1": {"vad": {"min_speech": 0.1}},
    "vad-0.4": {"vad": {"threshold": 0.4}},
    "min-silence-0.5": {"vad": {"min_silence": 0.5}},
    "max-speech-10": {"vad": {"max_speech": 10.0}},
    "max-speech-30": {"vad": {"max_speech": 30.0}},
    # (c) decoding: sherpa-onnx offers only greedy search for NeMo CTC and ignores blank_penalty, so these use the
    # model's raw scores through ctc.py (the app would need the same change).
    "ctc": {"rec": "ctc"},                       # our own greedy decoder (should match base closely)
    "ctc-blank-0.5": {"rec": "ctc", "blank": 0.5}, "ctc-blank-1": {"rec": "ctc", "blank": 1.0},
    "ctc-blank-2": {"rec": "ctc", "blank": 2.0}, "ctc-blank-3": {"rec": "ctc", "blank": 3.0},
    # The 8-bit model's rounding changes words by chance (501, 941). Averaging the scores of N passes over the audio, each
    # with its own +-1 LSB of noise, evens that out, at N times the time.
    "ctc-avg-2": {"rec": "ctc", "avg": 2}, "ctc-avg-4": {"rec": "ctc", "avg": 4},
    # (d) Hinglish Swift (Whisper) on every piece, for picking per piece afterwards (pick.py)
    "whisper": {"rec": "whisper"},
    # NVIDIA Nemotron 3.5 ASR streaming 0.6B (downloaded 16 Dec with the user's OK), same cuts, language "hi"
    "nemotron": {"rec": "nemotron"},
    "nemotron-lead": {"rec": "nemotron", "lead": 1.0},  # 1 s of silence before each piece (it drops first words)
    # Qwen3-ASR (Alibaba, Apache-2.0; downloaded 22 Dec with the user's OK), sherpa-onnx's own int8 export, same cuts.
    # It writes text with no word times (spread evenly over the piece, as for Whisper) and picks the language itself.
    "qwen3-0.6b": {"rec": "qwen3", "model": "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25"},
    "qwen3-1.7b": {"rec": "qwen3", "model": "qwen3-asr-1.7B-int8"},
    # Denoisers (downloaded 16 Dec with the user's OK; local-models/denoisers-2026-12-16, see DENOISERS). The whole
    # recording is cleaned once before anything else; "asr" variants still cut on the original audio, so only the
    # words change. "mix" keeps that share of the original under the cleaned audio (less of the warble that
    # denoisers leave, which recognisers dislike). dpdfnet:N limits how far it may turn noise down, in dB.
    "dn-gtcrn": {"denoise": "gtcrn"},
    "dn-gtcrn-asr": {"denoise": "gtcrn", "dn_vad": False},
    "dn-gtcrn-mix-asr": {"denoise": "gtcrn", "dn_vad": False, "mix": 0.3},
    "dn-dpdf": {"denoise": "dpdfnet"},
    "dn-dpdf-asr": {"denoise": "dpdfnet", "dn_vad": False},
    "dn-dpdf-12db-asr": {"denoise": "dpdfnet:12", "dn_vad": False},
    "dn-dpdf-mix-asr": {"denoise": "dpdfnet", "dn_vad": False, "mix": 0.3},
    # the reverse: the voice detector cuts on cleaned audio, the recogniser hears the original
    "dn-gtcrn-vad": {"denoise": "gtcrn", "dn_asr": False},
    "dn-dpdf-vad": {"denoise": "dpdfnet", "dn_asr": False},
}
DENOISERS = Path(os.environ.get("TRACE_DENOISERS", SPEECH_TEST.parent / "local-models" / "denoisers-2026-12-16"))


# ---------- audio ----------

def highpass(x, cutoff):
    """2nd-order Butterworth high-pass (RBJ cookbook biquad), run forward once, as a phone would."""
    try:
        from scipy.signal import butter, lfilter  # not installed here; same filter if someone has it
        b, a = butter(2, cutoff / (SR / 2), "high")
        return lfilter(b, a, x).astype(np.float32)
    except ImportError:
        pass
    w0 = 2 * np.pi * cutoff / SR
    alpha = np.sin(w0) / (2 * np.sqrt(0.5))
    cw = np.cos(w0)
    b0, b1, b2 = (1 + cw) / 2, -(1 + cw), (1 + cw) / 2
    a0, a1, a2 = 1 + alpha, -2 * cw, 1 - alpha
    b0, b1, b2, a1, a2 = b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0
    x1 = x2 = y1 = y2 = 0.0
    xs = x.astype(np.float64).tolist()
    ys = [0.0] * len(xs)
    for i, xi in enumerate(xs):  # plain recursion: about a minute for 42 minutes of audio
        yi = b0 * xi + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = xi; y2 = y1; y1 = yi
        ys[i] = yi
    return np.asarray(ys, dtype=np.float32)


def preprocess(audio, spec):
    if not spec:
        return audio
    kind, arg = spec.split(":")
    if kind == "lsb":
        rng = np.random.default_rng(int(arg))
        return (audio + rng.integers(-1, 2, len(audio)).astype(np.float32) / 32768.0).astype(np.float32)
    if kind == "hp":
        return highpass(audio, float(arg))
    raise ValueError(spec)


def db(x):
    return 20 * np.log10(max(float(np.sqrt(np.mean(x.astype(np.float64) ** 2))), 1e-9))


def moving_average(x, win):
    """Same as np.convolve(x, ones(win) / win, "same") (zeros beyond the ends), but from running sums: fast for
    1 s windows."""
    c = np.concatenate(([0.0], np.cumsum(x)))
    lo = np.clip(np.arange(len(x)) - win // 2, 0, len(x))
    hi = np.clip(np.arange(len(x)) - win // 2 + win, 0, len(x))
    return (c[hi] - c[lo]) / win


def apply_gain(piece, spec):
    if not spec:
        return piece
    kind, *args = spec.split(":")
    if kind == "rms":
        g = 10 ** ((float(args[0]) - db(piece)) / 20)
        return np.clip(piece * min(g, 10 ** 1.5), -1, 1).astype(np.float32)
    if kind == "quiet":
        level = db(piece)
        if level >= float(args[0]):
            return piece
        return np.clip(piece * 10 ** ((float(args[1]) - level) / 20), -1, 1).astype(np.float32)
    if kind == "peak":
        peak = float(np.max(np.abs(piece))) or 1e-9
        return np.clip(piece * 10 ** (float(args[0]) / 20) / peak, -1, 1).astype(np.float32)
    if kind == "agc":
        # Smooth gain from a running RMS (window args[0] s), aiming at -20 dBFS, at most +20 dB, never cutting speech
        # below the piece's own loudest stretch.
        win = max(1, min(len(piece), int(float(args[0]) * SR)))  # a piece shorter than the window: whole piece
        e = moving_average(piece.astype(np.float64) ** 2, win)
        rms = np.sqrt(np.maximum(e, 1e-12))
        target = 10 ** (-20 / 20)
        g = np.clip(target / rms, 0.1, 10.0)
        g = moving_average(g, win)
        return np.clip(piece * g, -1, 1).astype(np.float32)
    raise ValueError(spec)


def denoise(audio, spec, cache_dir: Path = None):
    """The whole recording through a sherpa-onnx offline denoiser: "gtcrn" | "dpdfnet" | "dpdfnet:<limit dB>".
    Cached as .npy under cache_dir (private, beside the eval) so variants that share it don't redo it."""
    model, _, limit = spec.partition(":")
    cache = cache_dir / f"denoised-{spec.replace(':', '-')}-{len(audio)}.npy" if cache_dir else None
    if cache and cache.exists():
        return np.load(cache)
    c = sherpa_onnx.OfflineSpeechDenoiserConfig()
    if model == "gtcrn":
        c.model.gtcrn.model = str(DENOISERS / "gtcrn_simple.onnx")
    elif model == "dpdfnet":
        c.model.dpdfnet.model = str(DENOISERS / "dpdfnet2.onnx")
        if limit:
            c.model.dpdfnet.attenuation_limit_db = float(limit)
    else:
        raise ValueError(spec)
    c.model.num_threads = THREADS
    out = np.asarray(sherpa_onnx.OfflineSpeechDenoiser(c)(audio, SR).samples, dtype=np.float32)
    out = np.pad(out, (0, max(0, len(audio) - len(out))))[:len(audio)]
    if cache:
        cache.parent.mkdir(parents=True, exist_ok=True)
        np.save(cache, out)
    return out


# ---------- cutting ----------

def vad_pieces(audio, params):
    """[(start s, end s)] per 10-minute window, a fresh detector per window, as ConversationTranscriber does."""
    out = []
    for w0 in range(0, len(audio), int(WINDOW * SR)):
        window = audio[w0:w0 + int(WINDOW * SR)]
        c = sherpa_onnx.VadModelConfig()
        c.silero_vad.model = str(VAD)
        c.silero_vad.threshold = params["threshold"]
        c.silero_vad.min_silence_duration = params["min_silence"]
        c.silero_vad.min_speech_duration = params["min_speech"]
        c.silero_vad.max_speech_duration = params["max_speech"]
        c.sample_rate = SR
        c.num_threads = 1
        vad = sherpa_onnx.VoiceActivityDetector(c, buffer_size_in_seconds=WINDOW + 60)
        step = c.silero_vad.window_size

        def drain():
            while not vad.empty():
                s = vad.front
                out.append(((w0 + s.start) / SR, (w0 + s.start + len(s.samples)) / SR))
                vad.pop()
        for i in range(0, len(window), step):
            vad.accept_waveform(window[i:i + step])
            drain()
        vad.flush()
        drain()
    return out


def merge_short(pieces, min_dur, max_gap, max_len=20.0):
    p = [list(x) for x in pieces]
    changed = True
    while changed:
        changed = False
        for i, (s, e) in enumerate(p):
            if e - s >= min_dur:
                continue
            gap_prev = s - p[i - 1][1] if i > 0 else 1e9
            gap_next = p[i + 1][0] - e if i + 1 < len(p) else 1e9
            j = i - 1 if gap_prev <= gap_next else i + 1
            gap = min(gap_prev, gap_next)
            if gap > max_gap:
                continue
            a, b = sorted((i, j))
            if p[b][1] - p[a][0] > max_len:
                continue
            p[a] = [p[a][0], p[b][1]]
            del p[b]
            changed = True
            break
    return [tuple(x) for x in p]


# ---------- recognisers ----------

class Sherpa:
    def __init__(self):
        self.r = sherpa_onnx.OfflineRecognizer.from_nemo_ctc(model=str(IC / "model.int8.onnx"), tokens=str(IC / "tokens.txt"),
                                                            num_threads=THREADS, decoding_method="greedy_search")

    def words(self, samples):
        """[(time s into the piece, word)], from token timestamps (a token starting with a space starts a word)."""
        s = self.r.create_stream()
        s.accept_waveform(SR, samples)
        self.r.decode_stream(s)
        res = s.result
        out = []
        for tok, t in zip(res.tokens, res.timestamps):
            if tok.startswith(" ") or not out:
                out.append([float(t), tok.strip()])
            else:
                out[-1][1] += tok
        if not res.tokens and res.text.strip():
            out = [[0.0, w] for w in res.text.split()]
        return [{"t": t, "w": w} for t, w in out if w]


class Ctc:
    def __init__(self, blank=0.0, avg=1):
        import ctc
        self.avg, self.rng = avg, np.random.default_rng(940)
        self.ctc = ctc
        self.rnnt = (IC / "joiner.onnx").exists()  # the second decoder (950)
        if self.rnnt:
            sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "public-hindi"))
            from rnnt import Model
            self.m = Model(IC, THREADS)
        else:
            self.m = ctc.Model(IC, THREADS)
        self.blank = blank

    def words(self, samples):
        if self.rnnt:
            return [{"t": w.start, "w": w.text, "min_prob": round(w.min_prob, 4), "mean_prob": round(w.mean_prob, 4),
                     "min_margin": round(min(t.margin for t in w.tokens), 4), "tokens": len(w.tokens),
                     "mean_logp": round(float(np.mean([t.mean_logp for t in w.tokens])), 4)} for w in self.m.words(self.m.tokens(samples, self.blank))]
        lp = self.m.logprobs(samples)
        if self.avg > 1 and len(lp):
            p = np.exp(lp)
            for _ in range(self.avg - 1):
                p += np.exp(self.m.logprobs((samples + self.rng.integers(-1, 2, len(samples)) / 32768.0).astype(np.float32)))
            with np.errstate(divide="ignore"):
                lp = np.log(p / self.avg)
        toks = self.m.greedy(lp, self.blank)
        out = []
        for w in self.m.words(toks):
            # second-best non-blank, non-same token at each of the word's token frames: how close the call was
            margins = []
            for t in w.tokens:
                row = lp[t.frame].copy()
                best = row[t.id]
                row[t.id] = -np.inf
                margins.append(float(np.exp(best) - np.exp(row.max())))
            out.append({"t": w.start, "w": w.text, "min_prob": round(w.min_prob, 4), "mean_prob": round(w.mean_prob, 4),
                        "min_margin": round(min(margins), 4), "tokens": len(w.tokens),
                        "mean_logp": round(float(np.mean([t.mean_logp for t in w.tokens])), 4)})
        return out


class Nemotron:
    """Nemotron 3.5 streaming transducer, fed one piece at a time like IndicConformer (560 ms chunks inside)."""
    PUNCT = str.maketrans("", "", ",.?!\u0964\u0965\"'\u201c\u201d\u2018\u2019:;")

    def __init__(self, method="greedy_search", hotwords=None, score=1.5, lead=0.0):
        self.lead = lead
        kw = dict(hotwords_file=str(hotwords), hotwords_score=score) if hotwords else {}
        self.r = sherpa_onnx.OnlineRecognizer.from_transducer(
            encoder=str(NEMOTRON / "encoder.int8.onnx"), decoder=str(NEMOTRON / "decoder.int8.onnx"),
            joiner=str(NEMOTRON / "joiner.int8.onnx"), tokens=str(NEMOTRON / "tokens.txt"), num_threads=THREADS,
            decoding_method=method, **kw)

    def words(self, samples):
        s = self.r.create_stream()
        s.set_option("language", "hi")
        if self.lead:
            s.accept_waveform(SR, np.zeros(int(self.lead * SR), dtype=np.float32))
        s.accept_waveform(SR, samples)
        s.accept_waveform(SR, np.zeros(SR, dtype=np.float32))  # 1 s of silence pushes the last chunk through
        s.input_finished()
        while self.r.is_ready(s):
            self.r.decode_stream(s)
        res = self.r.get_result_all(s)
        out = []
        for tok, t in zip(res.tokens, res.timestamps):
            if tok.startswith(" ") or tok.startswith("\u2581") or not out:
                out.append([float(t), tok.replace("\u2581", " ").strip()])
            else:
                out[-1][1] += tok
        # punctuation is the model's own (IndicConformer writes none); drop it so only words are compared
        return [{"t": min(max(0.0, t - self.lead), len(samples) / SR), "w": w.translate(self.PUNCT)}
                for t, w in out if w.translate(self.PUNCT)]


class Qwen3:
    """Qwen3-ASR through sherpa-onnx's OfflineRecognizer (audio encoder + Qwen3 LLM decoder), one piece at a time."""
    PUNCT = str.maketrans("", "", ",.?!\u0964\u0965\"'\u201c\u201d\u2018\u2019:;\u060c\u061f\u3001\u3002\uff0c\uff1f\uff01")

    def __init__(self, model):
        d = QWEN3 / model
        self.r = sherpa_onnx.OfflineRecognizer.from_qwen3_asr(
            conv_frontend=str(d / "conv_frontend.onnx"), encoder=str(d / "encoder.int8.onnx"),
            decoder=str(d / "decoder.int8.onnx"), tokenizer=str(d / "tokenizer"), num_threads=THREADS,
            max_total_len=512, max_new_tokens=256)

    def words(self, samples):
        s = self.r.create_stream()
        s.accept_waveform(SR, samples)
        self.r.decode_stream(s)
        ws = [w.translate(self.PUNCT) for w in s.result.text.split()]
        ws = [w for w in ws if w]
        dur = len(samples) / SR
        return [{"t": dur * i / max(1, len(ws)), "w": w} for i, w in enumerate(ws)]


class Whisper:
    def __init__(self):
        self.r = sherpa_onnx.OfflineRecognizer.from_whisper(
            encoder=str(SWIFT / "encoder.int8.onnx"), decoder=str(SWIFT / "decoder.int8.onnx"), tokens=str(SWIFT / "tokens.txt"),
            language="en", task="transcribe", num_threads=THREADS, tail_paddings=-1)

    def words(self, samples):
        s = self.r.create_stream()
        s.set_option("max_tokens_per_second", "30")
        s.accept_waveform(SR, samples)
        self.r.decode_stream(s)
        # Whisper gives no word times here: spread the words evenly over the piece (only used to file them).
        ws = s.result.text.split()
        dur = len(samples) / SR
        return [{"t": dur * i / max(1, len(ws)), "w": w} for i, w in enumerate(ws)]


# ---------- run ----------

def run(eval_dir: Path, name: str):
    short = os.environ.get("SCORED_ONLY") == "1" and name != "phone"
    trained = "-" + IC.name if "TRACE_IC" in os.environ and name != "phone" else ""
    out = eval_dir / "runs" / (name + trained + ("-scored" if short else ""))  # never over a full run of today's model
    out.mkdir(parents=True, exist_ok=True)
    if name == "phone":  # what the phone wrote, line by line (no word times: a line's words are filed under it)
        lines = json.loads((eval_dir / "lines.json").read_text(encoding="utf-8"))
        result = [{"id": i, "start": l["startMs"] / 1000, "end": l["endMs"] / 1000, "text": l["model"],
                   "words": [{"t": (l["startMs"] + (l["endMs"] - l["startMs"]) * k / max(1, len(l["model"].split()))) / 1000, "w": w}
                             for k, w in enumerate(l["model"].split())]} for i, l in enumerate(lines)]
        (out / "pieces.json").write_text(json.dumps({"variant": name, "pieces": result}, ensure_ascii=False), encoding="utf-8")
        write_words(eval_dir, out, result)
        print(f"phone: {len(result)} lines", flush=True)
        return
    t0 = time.time()
    jobs = int(os.environ.get("JOBS", "1"))
    if jobs > 1:  # the pieces shared out: about 0.7 GB of memory per process, so look at what's free first
        from multiprocessing import Pool
        with Pool(jobs) as pool:
            parts = pool.starmap(recognise, [(eval_dir, name, short, k, jobs) for k in range(jobs)])
    else:
        parts = [recognise(eval_dir, name, short, 0, 1)]
    result = sorted((r for p in parts for r in p[0]), key=lambda r: r["id"])
    (out / "pieces.json").write_text(json.dumps({"variant": name, "spec": VARIANTS[name], "pieces": result}, ensure_ascii=False), encoding="utf-8")
    write_words(eval_dir, out, result)
    print(f"{name}: {len(result)} pieces, {sum(len(p['words']) for p in result)} words, {time.time() - t0:.0f} s"
          f" (recognising {sum(p[1] for p in parts):.0f} s, peak memory {max((p[2] for p in parts), key=str)} MB)", flush=True)


def recognise(eval_dir: Path, name: str, short: bool, k: int, jobs: int):
    """Every jobs-th piece, from the k-th: (results, seconds spent recognising, peak memory)."""
    v = VARIANTS[name]
    audio = preprocess(read_wav(eval_dir / "audio.wav"), v.get("pre"))
    vad_audio = audio
    if "denoise" in v:
        clean = denoise(audio, v["denoise"], eval_dir / "cache")
        if v.get("mix"):
            clean = ((1 - v["mix"]) * clean + v["mix"] * audio).astype(np.float32)
        vad_audio = clean if v.get("dn_vad", True) else audio
        audio = clean if v.get("dn_asr", True) else audio
    params = dict(PHONE_VAD, **v.get("vad", {}))
    pieces = vad_pieces(vad_audio, params)
    if "merge" in v:
        pieces = merge_short(pieces, *v["merge"])
    if short:  # skip what no reference covers: same scores, in under half the time
        meta = json.loads((eval_dir / "meta.json").read_text())
        lo, hi = (int(t.split(":")[0]) * 60 + int(t.split(":")[1]) for t in meta["range"])
        spans = [(l["startMs"] / 1000, l["endMs"] / 1000) for l in json.loads((eval_dir / "lines.json").read_text(encoding="utf-8"))
                 if l["correctedBy"] == "you"] + [(lo, hi)]
        pieces = [p for p in pieces if any(a < p[1] + 0.3 and b > p[0] - 0.3 for a, b in spans)]
    rec = {"sherpa": Sherpa, "ctc": lambda: Ctc(v.get("blank", 0.0), v.get("avg", 1)), "whisper": Whisper,
           "nemotron": lambda: Nemotron(v.get("method", "greedy_search"), v.get("hotwords"), v.get("hotwords_score", 1.5),
                                        v.get("lead", 0.0)),
           "qwen3": lambda: Qwen3(v["model"]),
           }[v.get("rec", "sherpa")]()
    t_rec = 0.0
    pad, ctx = v.get("pad", 0.0), v.get("context", 0.0)
    result = []
    for i, (s, e) in enumerate(pieces):
        if i % jobs != k:
            continue
        a, b = max(0.0, s - pad - ctx), min(len(audio) / SR, e + pad + ctx)
        samples = apply_gain(audio[int(a * SR):int(b * SR)], v.get("gain"))
        t1 = time.time()
        words = rec.words(samples)
        t_rec += time.time() - t1
        for w in words:
            w["t"] = round(a + w["t"], 3)
        if ctx:
            words = [w for w in words if s - pad <= w["t"] < e + pad]
        result.append({"id": i, "start": round(s, 3), "end": round(e, 3), "text": " ".join(w["w"] for w in words), "words": words})
    return result, t_rec, peak_mb()


def peak_mb():
    """Peak working set of this process (Windows), to compare models' memory; "?" elsewhere."""
    try:
        import ctypes
        from ctypes import wintypes

        class PMC(ctypes.Structure):
            _fields_ = [("cb", wintypes.DWORD), ("PageFaultCount", wintypes.DWORD)] + [
                (n, ctypes.c_size_t) for n in ("PeakWorkingSetSize", "WorkingSetSize", "QuotaPeakPagedPoolUsage",
                                               "QuotaPagedPoolUsage", "QuotaPeakNonPagedPoolUsage",
                                               "QuotaNonPagedPoolUsage", "PagefileUsage", "PeakPagefileUsage")]
        c = PMC()
        c.cb = ctypes.sizeof(c)
        k = ctypes.WinDLL("kernel32")
        k.GetCurrentProcess.restype = wintypes.HANDLE
        f = k.K32GetProcessMemoryInfo
        f.argtypes = [wintypes.HANDLE, ctypes.c_void_p, wintypes.DWORD]
        f(k.GetCurrentProcess(), ctypes.byref(c), c.cb)
        return round(c.PeakWorkingSetSize / 2 ** 20)
    except Exception:
        return "?"


def write_words(eval_dir: Path, out: Path, pieces):
    """words.tsv (by piece start) and words-yours.tsv (each word filed under the corrected line holding its time)."""
    rows = []
    wid = 0
    for p in pieces:
        for w in p["words"]:
            w["id"] = wid
            rows.append(f"{wid}\t{p['start']:.3f}\t{w['w']}")
            wid += 1
    (out / "words.tsv").write_text("\n".join(rows) + "\n", encoding="utf-8")
    lines = [l for l in json.loads((eval_dir / "lines.json").read_text(encoding="utf-8")) if l["correctedBy"] == "you"]
    spans = [(l["startMs"] / 1000, l["endMs"] / 1000) for l in lines]
    filed = []
    for p in pieces:
        for w in p["words"]:
            best = None
            for k, (s, e) in enumerate(spans):
                if s - 0.25 <= w["t"] < e + 0.25:
                    d = 0 if s <= w["t"] < e else min(abs(w["t"] - s), abs(w["t"] - e))
                    if best is None or d < best[0]:
                        best = (d, k)
            if best is not None:
                k = best[1]
                filed.append((k, w["t"], f"{w['id']}\t{int(spans[k][0])}\t{w['w']}"))
    filed.sort()
    (out / "words-yours.tsv").write_text("\n".join(r for _, _, r in filed) + "\n", encoding="utf-8")


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    eval_dir = Path(sys.argv[1])
    if sys.argv[2] == "--list":
        for k, v in VARIANTS.items():
            print(f"{k:20s} {v}")
        return
    for name in sys.argv[2:]:
        run(eval_dir, name)


if __name__ == "__main__":
    main()
