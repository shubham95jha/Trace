"""IndicConformer on the PC with its raw scores: features, the model, and CTC decoding (decisions 500-509).

sherpa-onnx gives only the text for this model. Here the same ONNX file runs through `ort.py`, with features
computed the way sherpa-onnx computes them for NeMo models (kaldi-native-fbank: 25 ms Hann frames every 10 ms,
pre-emphasis 0.97, 512-point FFT, 80 librosa/Slaney mel bands 0-8 kHz, plus 2^-24, log, no DC removal, no dither, frames
centred (snip_edges false), then each feature normalised over the piece: the model's `normalize_type=per_feature`).
`check` in replay.py compares this greedy text with sherpa-onnx's piece by piece, so we know how close it is.

What this gives that sherpa-onnx doesn't: each token's frame scores, for "unsure words" (confidence), and
decodings sherpa-onnx can't do for CTC (a blank penalty).
"""
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

SR = 16000
FRAME, SHIFT, NFFT, NMEL = 400, 160, 512, 80
SUBSAMPLE = 4  # one output frame per 40 ms
FRAME_SECONDS = SHIFT * SUBSAMPLE / SR


def _mel_banks(top=SR / 2):
    """librosa.filters.mel(sr=16000, n_fft=512, n_mels=80, fmin=0, fmax=top, htk=False, norm='slaney')."""
    def hz_to_mel(f):
        f = np.asarray(f, dtype=np.float64)
        mel = f / (200.0 / 3)
        min_log_hz, min_log_mel, logstep = 1000.0, 1000.0 / (200.0 / 3), np.log(6.4) / 27.0
        return np.where(f >= min_log_hz, min_log_mel + np.log(np.maximum(f, 1e-10) / min_log_hz) / logstep, mel)

    def mel_to_hz(m):
        m = np.asarray(m, dtype=np.float64)
        f = (200.0 / 3) * m
        min_log_hz, min_log_mel, logstep = 1000.0, 1000.0 / (200.0 / 3), np.log(6.4) / 27.0
        return np.where(m >= min_log_mel, min_log_hz * np.exp(logstep * (m - min_log_mel)), f)

    fft_freqs = np.linspace(0, SR / 2, NFFT // 2 + 1)
    mel_f = mel_to_hz(np.linspace(hz_to_mel(0.0), hz_to_mel(top), NMEL + 2))
    fdiff = np.diff(mel_f)
    ramps = mel_f[:, None] - fft_freqs[None, :]
    weights = np.zeros((NMEL, NFFT // 2 + 1))
    for i in range(NMEL):
        lower = -ramps[i] / fdiff[i]
        upper = ramps[i + 2] / fdiff[i + 1]
        weights[i] = np.maximum(0, np.minimum(lower, upper))
    enorm = 2.0 / (mel_f[2:NMEL + 2] - mel_f[:NMEL])
    weights *= enorm[:, None]
    return weights.astype(np.float32)


MEL = _mel_banks()
WINDOW = (0.5 - 0.5 * np.cos(2 * np.pi * np.arange(FRAME) / (FRAME - 1))).astype(np.float32)
GUARD = np.float32(2 ** -24)  # NeMo adds this before the log; sherpa-onnx too (measured, decision 951)
AS_TRAINED = (WINDOW, MEL)  # what sherpa-onnx does for CTC models, and what the model learnt with
AS_RNNT = (WINDOW ** np.float32(0.85), _mel_banks(7600.0))  # what sherpa-onnx 2.0.3 does for NeMo transducers: "povey" window, up to 7,600 Hz


def fbank(samples: np.ndarray, how=AS_TRAINED) -> np.ndarray:
    """Log-mel features, shape (frames, 80), as kaldi-native-fbank with sherpa-onnx's NeMo options (its NeMo transducers: how=AS_RNNT)."""
    x = np.asarray(samples, dtype=np.float32)
    n = len(x)
    frames = (n + SHIFT // 2) // SHIFT
    if frames == 0:
        return np.zeros((0, NMEL), np.float32)
    starts = np.arange(frames) * SHIFT + SHIFT // 2 - FRAME // 2
    idx = starts[:, None] + np.arange(FRAME)[None, :]
    idx = np.where(idx < 0, -idx - 1, idx)
    idx = np.where(idx >= n, 2 * n - 1 - idx, idx)
    idx = np.clip(idx, 0, n - 1)
    f = x[idx].astype(np.float32)
    # Pre-emphasis, Kaldi style: the first sample is scaled by (1 - 0.97).
    pre = f.copy()
    pre[:, 1:] = f[:, 1:] - 0.97 * f[:, :-1]
    pre[:, 0] = f[:, 0] - 0.97 * f[:, 0]
    pre *= how[0]
    spec = np.fft.rfft(pre, n=NFFT, axis=1)
    power = (spec.real ** 2 + spec.imag ** 2).astype(np.float32)
    mel = power @ how[1].T
    return np.log(mel + GUARD).astype(np.float32)


def normalize(feats: np.ndarray) -> np.ndarray:
    """NeMo per_feature: each band minus its mean over the piece, divided by its (n-1) standard deviation + 1e-5."""
    if len(feats) < 2:
        return feats - feats.mean(axis=0, keepdims=True)
    mean = feats.mean(axis=0, keepdims=True)
    std = np.sqrt(((feats - mean) ** 2).sum(axis=0, keepdims=True) / (len(feats) - 1)) + 1e-5
    return ((feats - mean) / std).astype(np.float32)


@dataclass
class Token:
    id: int
    text: str
    frame: int          # first frame the token was emitted at
    frames: int         # frames it held (its run in the greedy path)
    prob: float         # its best frame's probability (0..1)
    mean_logp: float    # mean log-probability over its run


@dataclass
class Word:
    text: str           # Devanagari, as the model writes it
    start: float        # seconds into the piece
    end: float
    tokens: list = field(default_factory=list)

    @property
    def min_prob(self):
        return min(t.prob for t in self.tokens)

    @property
    def mean_prob(self):
        return float(np.mean([t.prob for t in self.tokens]))


class Model:
    def __init__(self, model_dir, threads=4):
        from ort import Ort, Session
        d = Path(model_dir)
        self.ort = Ort()
        self.ort.selftest()
        self.session = Session(self.ort, str(d / "model.int8.onnx"), threads)
        self.vocab = {}
        for line in (d / "tokens.txt").read_text(encoding="utf-8").splitlines():
            if not line.strip():
                continue
            tok, i = line.rsplit(" ", 1)
            self.vocab[int(i)] = tok
        self.blank = max(self.vocab)

    def logprobs(self, samples: np.ndarray) -> np.ndarray:
        """(output frames, vocab) log-probabilities for one piece of 16 kHz audio in -1..1."""
        feats = normalize(fbank(samples))
        if len(feats) < 9:  # too short for the subsampling
            return np.zeros((0, len(self.vocab)), np.float32)
        out = self.session.run({"audio_signal": feats.T[None].copy(), "length": np.array([len(feats)], np.int64)})
        return out["logprobs"][0]

    def greedy(self, lp: np.ndarray, blank_penalty: float = 0.0):
        """Best token per frame, repeats merged, blanks dropped. blank_penalty lowers the blank's log score."""
        if len(lp) == 0:
            return []
        scores = lp.copy()
        if blank_penalty:
            scores[:, self.blank] -= blank_penalty
        best = scores.argmax(axis=1)
        tokens = []
        prev = -1
        for t, b in enumerate(best):
            if b != self.blank and b != prev:
                tokens.append([b, t, 1, [lp[t, b]]])
            elif b != self.blank and b == prev:
                tokens[-1][2] += 1
                tokens[-1][3].append(lp[t, b])
            prev = b
        return [Token(int(b), self.vocab[int(b)], t, n, float(np.exp(max(lps))), float(np.mean(lps))) for b, t, n, lps in tokens]

    @staticmethod
    def text(tokens) -> str:
        return "".join(t.text for t in tokens).replace("▁", " ").strip()

    @staticmethod
    def words(tokens):
        """Tokens grouped into words (a token starting with ▁ starts a word), with times in seconds."""
        out = []
        for t in tokens:
            if t.text.startswith("▁") or not out:
                out.append(Word("", t.frame * FRAME_SECONDS, 0.0))
            w = out[-1]
            w.text += t.text.replace("▁", "")
            w.tokens.append(t)
            w.end = (t.frame + t.frames) * FRAME_SECONDS
        return [w for w in out if w.text]
