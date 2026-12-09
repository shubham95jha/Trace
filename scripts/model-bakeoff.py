"""Speech-model bake-off on the PC: one model ("arm") per run, same audio, same pieces as the phone (decisions 350+).

Every arm gets the SAME input: a 16 kHz mono 16-bit WAV, cut into pieces by the voice detector exactly as
Conversation mode does on the phone (Silero VAD 0.5 / 0.3 s / 0.25 s / max 20 s, 10-minute windows, 4 threads),
and each piece is recognised whole. Only the speech model changes, so the word error rates of two arms can be
compared with each other. (Not with the phone's numbers: the PC input and segmentation differ.)

Run with the speech-test venv, from the repo root, one process per arm (so peak memory is that model's own):
  ../speech-test/.venv/Scripts/python.exe -I scripts/model-bakeoff.py <arm> <kind> <model dir> <in.wav> <out dir>
    kind: nemo-ctc (IndicConformer and NeMo CTC exports) | omnilingual-ctc | qwen3-asr | whisper
Then score every <arm>.md at once with tools/transcript-score against your corrections. Measured in decision 350.

Writes <out dir>/<arm>.md ("[mm:ss] Speaker 1: text", one line per piece) and <arm>.json (timings, memory).
The transcript is private (family speech): keep <out dir> under local-audio/. Prints only counts and timings.
"""
import json, sys, time, wave
from pathlib import Path
import numpy as np
import sherpa_onnx

SR = 16000
THREADS = 4
WINDOW = 600.0  # Conversation mode runs the voice detector over 10-minute windows
HERE = Path(__file__).resolve().parent
VAD_MODEL = next(p / "speech-test" / "models" / "vad" / "silero_vad.onnx" for p in HERE.parents
                 if (p / "speech-test" / "models" / "vad" / "silero_vad.onnx").exists())


def peak_memory_mb():
    """Peak working set of this process (what Task Manager calls peak memory), in MB."""
    if sys.platform == "win32":
        import ctypes
        from ctypes import wintypes

        class Counters(ctypes.Structure):
            _fields_ = [("cb", wintypes.DWORD), ("PageFaultCount", wintypes.DWORD),
                        ("PeakWorkingSetSize", ctypes.c_size_t), ("WorkingSetSize", ctypes.c_size_t),
                        ("QuotaPeakPagedPoolUsage", ctypes.c_size_t), ("QuotaPagedPoolUsage", ctypes.c_size_t),
                        ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t), ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
                        ("PagefileUsage", ctypes.c_size_t), ("PeakPagefileUsage", ctypes.c_size_t)]
        c = Counters(); c.cb = ctypes.sizeof(c)
        psapi = ctypes.WinDLL("psapi"); kernel = ctypes.WinDLL("kernel32")
        kernel.GetCurrentProcess.restype = wintypes.HANDLE
        psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.POINTER(Counters), wintypes.DWORD]
        psapi.GetProcessMemoryInfo(kernel.GetCurrentProcess(), ctypes.byref(c), c.cb)
        return c.PeakWorkingSetSize / 1e6
    import resource
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1e3


def read_wav(path):
    with wave.open(str(path), "rb") as w:
        assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (SR, 1, 2), "need 16 kHz mono 16-bit PCM"
        return np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768.0


def speech_pieces(audio):
    """The voice detector's pieces, per 10-minute window, as on the phone: [(start s, end s, samples)]."""
    pieces = []
    for w0 in range(0, len(audio), int(WINDOW * SR)):
        window = audio[w0:w0 + int(WINDOW * SR)]
        c = sherpa_onnx.VadModelConfig()
        c.silero_vad.model = str(VAD_MODEL)
        c.silero_vad.threshold = 0.5
        c.silero_vad.min_silence_duration = 0.3
        c.silero_vad.min_speech_duration = 0.25
        c.silero_vad.max_speech_duration = 20.0
        c.sample_rate = SR
        c.num_threads = 1
        vad = sherpa_onnx.VoiceActivityDetector(c, buffer_size_in_seconds=WINDOW + 60)
        step = c.silero_vad.window_size

        def drain():
            while not vad.empty():
                s = vad.front
                pieces.append(((w0 + s.start) / SR, (w0 + s.start + len(s.samples)) / SR, np.array(s.samples, dtype=np.float32)))
                vad.pop()
        for i in range(0, len(window), step):
            vad.accept_waveform(window[i:i + step])
            drain()
        vad.flush()
        drain()
    return pieces


def load(kind, d):
    d = Path(d)
    if kind == "nemo-ctc":
        return sherpa_onnx.OfflineRecognizer.from_nemo_ctc(
            model=str(d / "model.int8.onnx"), tokens=str(d / "tokens.txt"), num_threads=THREADS, decoding_method="greedy_search")
    if kind == "omnilingual-ctc":
        return sherpa_onnx.OfflineRecognizer.from_omnilingual_asr_ctc(
            model=str(d / "model.int8.onnx"), tokens=str(d / "tokens.txt"), num_threads=THREADS, decoding_method="greedy_search")
    if kind == "qwen3-asr":
        one = lambda pattern: str(next(iter(sorted(d.glob(pattern)))))
        # A 20 s piece of fast Hindi can need a few hundred tokens; the defaults (128 new, 512 total) cut it short.
        return sherpa_onnx.OfflineRecognizer.from_qwen3_asr(
            conv_frontend=one("conv_frontend*.onnx"), encoder=one("encoder*.onnx"), decoder=one("decoder*.onnx"),
            tokenizer=str(d / "tokenizer"), num_threads=THREADS, max_new_tokens=512, max_total_len=1536)
    if kind == "whisper":
        return sherpa_onnx.OfflineRecognizer.from_whisper(
            encoder=str(d / "encoder.int8.onnx"), decoder=str(d / "decoder.int8.onnx"), tokens=str(d / "tokens.txt"),
            language="hi", task="transcribe", tail_paddings=-1, num_threads=THREADS)
    raise SystemExit(f"unknown kind {kind}")


def clock(t):
    t = int(max(0, t)); return f"{t // 60:02d}:{t % 60:02d}"


def main():
    arm, kind, model_dir, wav, out = sys.argv[1], sys.argv[2], sys.argv[3], Path(sys.argv[4]), Path(sys.argv[5])
    out.mkdir(parents=True, exist_ok=True)
    audio = read_wav(wav)
    pieces = speech_pieces(audio)
    memory_before_model = peak_memory_mb()
    t0 = time.perf_counter()
    rec = load(kind, model_dir)
    load_s = time.perf_counter() - t0
    lines, slowest, t0 = [], 0.0, time.perf_counter()
    for a, b, samples in pieces:
        t1 = time.perf_counter()
        s = rec.create_stream()
        if kind == "whisper":
            s.set_option("max_tokens_per_second", "30")
        s.accept_waveform(SR, samples)
        rec.decode_stream(s)
        text = s.result.text.strip()
        slowest = max(slowest, (time.perf_counter() - t1) / max(b - a, 0.01))
        if text:
            lines.append(f"[{clock(a)}] Speaker 1: {text}\n")
    decode_s = time.perf_counter() - t0
    audio_s, speech_s = len(audio) / SR, sum(b - a for a, b, _ in pieces)
    (out / f"{arm}.md").write_text("".join(lines), encoding="utf-8")
    stats = dict(arm=arm, kind=kind, model_dir=str(model_dir), threads=THREADS, sherpa_onnx=sherpa_onnx.__version__,
                 audio_s=round(audio_s, 1), speech_s=round(speech_s, 1), pieces=len(pieces), lines=len(lines),
                 words=sum(len(l.split(": ", 1)[1].split()) for l in lines),
                 load_s=round(load_s, 2), decode_s=round(decode_s, 1), rtf=round(decode_s / audio_s, 3),
                 slowest_piece_rtf=round(slowest, 3),
                 peak_mb_before_model=round(memory_before_model), peak_mb=round(peak_memory_mb()))
    (out / f"{arm}.json").write_text(json.dumps(stats, indent=1), encoding="utf-8")
    print(json.dumps(stats))


if __name__ == "__main__":
    main()
