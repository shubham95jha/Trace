"""Voiceprint bake-off, step 1: for one embedding model and one recording, run the phone's
per-window pipeline (diarization -> window-speaker voiceprints -> VAD pieces -> cut at speaker
changes -> own voiceprints for uncovered pieces) at several diarization thresholds, and save
everything the labelling rules need. No speech recognition (same for every arm).
Usage: extract.py MODEL.onnx AUDIO OUT.pkl THREADS TH1,TH2,... [ENROLL.wav ...]"""
import ctypes, pickle, sys, time
from ctypes import wintypes
from pathlib import Path
import numpy as np

sys.path.insert(0, r"C:\Users\Shubham\Desktop\second\speech-test")
import run_test as rt  # noqa: E402
import sherpa_onnx  # noqa: E402

model, audio, out, threads, ths = sys.argv[1:6]
enroll_files = sys.argv[6:]
threads = int(threads)
ths = [float(x) for x in ths.split(",")]
SR = rt.SAMPLE_RATE
WINDOW = 600
OWN = 100_000
M = rt.MODELS


class PMC(ctypes.Structure):
    _fields_ = [("cb", wintypes.DWORD), ("PageFaultCount", wintypes.DWORD)] + [
        (n, ctypes.c_size_t) for n in ("PeakWorkingSetSize", "WorkingSetSize", "QuotaPeakPagedPoolUsage",
                                       "QuotaPagedPoolUsage", "QuotaPeakNonPagedPoolUsage", "QuotaNonPagedPoolUsage",
                                       "PagefileUsage", "PeakPagefileUsage")]


def peak_mb():
    c = PMC(); c.cb = ctypes.sizeof(PMC)
    k = ctypes.WinDLL("kernel32"); k.GetCurrentProcess.restype = wintypes.HANDLE; k.K32GetProcessMemoryInfo(wintypes.HANDLE(k.GetCurrentProcess()), ctypes.byref(c), c.cb)
    return c.PeakWorkingSetSize / 2**20


samples = rt.load_audio(Path(audio))
mem0 = peak_mb()
ex = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=model, num_threads=threads))


def emb(x):
    if len(x) < SR // 2:
        return None
    s = ex.create_stream(); s.accept_waveform(SR, x); s.input_finished()
    return np.array(ex.compute(s), dtype=np.float32) if ex.is_ready(s) else None


# Speed of one voiceprint (like enrollment / a window-speaker): 10 s of speech, median of 5.
t10 = []
probe = samples[60 * SR:70 * SR] if len(samples) > 70 * SR else samples[: 10 * SR]
for _ in range(5):
    t = time.perf_counter(); v = emb(probe); t10.append(time.perf_counter() - t)
dim = len(v)

enroll = {}
for f in enroll_files:
    x = rt.load_audio(Path(f))
    speech = np.concatenate([c.samples for c in rt.speech_chunks(x)])  # ofSpeech: silences cut out
    enroll[Path(f).stem] = emb(speech)

chunks_by_w = {}
n_win = (len(samples) + WINDOW * SR - 1) // (WINDOW * SR)
for w in range(n_win):
    chunks_by_w[w] = rt.speech_chunks(samples[w * WINDOW * SR:(w + 1) * WINDOW * SR])


def most_overlap(s, e, turns):
    talk = {}
    for a, b, k in turns:
        ov = min(e, b) - max(s, a)
        if ov > 0: talk[k] = talk.get(k, 0) + ov
    return max(talk, key=talk.get) if talk else None


def nearest(s, e, turns, max_gap=2.0):
    c = [(max(a - e, s - b, 0.0), k) for a, b, k in turns]
    c = [x for x in c if x[0] <= max_gap]
    return min(c, key=lambda x: x[0])[1] if c else None


def split(s, e, turns, min_run=1.0):
    """SpeakerLabels.splitAtSpeakerChanges."""
    main = most_overlap(s, e, turns)
    if main is None: return []
    inside = sorted([t for t in turns if min(e, t[1]) > max(s, t[0])], key=lambda t: t[0])
    if len({t[2] for t in inside}) < 2: return [(s, e, main)]
    pts = sorted({p for p in [s, e] + [x for t in inside for x in t[:2]] if s <= p <= e})
    runs = []
    for a, b in zip(pts, pts[1:]):
        cov = [t[2] for t in inside if t[0] <= a and t[1] >= b]
        who = cov[-1] if cov else None
        if runs and (who is None or who == runs[-1][2]): runs[-1] = (runs[-1][0], b, runs[-1][2])
        else: runs.append((a, b, who if who is not None else main))
    out = []
    for r in runs:
        if out and (r[1] - r[0] < min_run or r[2] == out[-1][2]): out[-1] = (out[-1][0], r[1], out[-1][2])
        else: out.append(r)
    if len(out) > 1 and out[0][1] - out[0][0] < min_run:
        out[1] = (out[0][0], out[1][1], out[1][2]); out = out[1:]
    return out


runs_out = {}
for th in ths:
    t0 = time.perf_counter()
    dia = sherpa_onnx.OfflineSpeakerDiarization(sherpa_onnx.OfflineSpeakerDiarizationConfig(
        segmentation=sherpa_onnx.OfflineSpeakerSegmentationModelConfig(
            pyannote=sherpa_onnx.OfflineSpeakerSegmentationPyannoteModelConfig(model=str(M / "speaker-segmentation" / "model.onnx")),
            num_threads=threads),
        embedding=sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=model, num_threads=threads),
        clustering=sherpa_onnx.FastClusteringConfig(num_clusters=-1, threshold=th), min_duration_on=0.3, min_duration_off=0.5))
    all_turns, prints, first, pieces = [], {}, {}, []
    dia_s = 0.0
    for w in range(n_win):
        seg = samples[w * WINDOW * SR:(w + 1) * WINDOW * SR]; off = w * WINDOW
        t = time.perf_counter()
        turns = [(off + x.start, off + x.end, (w, x.speaker)) for x in dia.process(seg).sort_by_start_time()] if len(seg) >= SR else []
        dia_s += time.perf_counter() - t
        all_turns += turns
        by = {}
        for tr in turns: by.setdefault(tr[2], []).append(tr)
        for k, theirs in by.items():
            tot, keep = 0.0, []
            for tr in sorted(theirs, key=lambda tr: -(tr[1] - tr[0])):
                if tot >= 30.0: break
                keep.append(tr); tot += tr[1] - tr[0]
            a = np.concatenate([seg[int((tr[0] - off) * SR):int((tr[1] - off) * SR)] for tr in keep])
            if len(a) >= SR:
                v = emb(a)
                if v is not None: prints[k] = v
            first[k] = min(tr[0] for tr in theirs)
        for idx, c in enumerate(chunks_by_w[w]):
            s = off + c.start; e = s + len(c.samples) / SR
            runs = split(s, e, turns)
            if len(runs) > 1:
                pieces += runs; continue
            spk = most_overlap(s, e, turns)
            if spk is None and e - s >= 1.0:
                v = emb(c.samples)
                if v is not None:
                    spk = (w, OWN + idx); prints[spk] = v; first[spk] = s
            pieces.append((s, e, spk if spk is not None else nearest(s, e, turns)))
    runs_out[th] = dict(turns=all_turns, prints=prints, first=first, pieces=pieces, seconds=time.perf_counter() - t0, dia_seconds=dia_s)
    print(f"{Path(model).stem} {Path(audio).stem} th={th}: {len({t[2] for t in all_turns})} window-speakers, "
          f"{time.perf_counter() - t0:.0f} s", flush=True)

pickle.dump(dict(model=Path(model).name, audio=Path(audio).name, audio_seconds=len(samples) / SR, dim=dim,
                 emb10s_ms=1000 * float(np.median(t10)), threads=threads, peak_mb=peak_mb(), base_mb=mem0,
                 enroll=enroll, runs=runs_out), open(out, "wb"))
print("saved", out, f"dim={dim} 10s-voiceprint={1000*np.median(t10):.0f} ms peak={peak_mb():.0f} MB")
