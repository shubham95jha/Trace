"""Makes clean speech sound like a phone lying on a table (decisions 940-954): echo, noise, a quiet voice, a second voice.

Everything is random but fixed by a seed, so a recording gets the same treatment in every run. Works on 16 kHz float audio.
Conditions: clean, echo, noise, quiet (speech barely above the noise), two (a second voice 3-10 dB lower), far (a second voice 10-20 dB
lower), table (echo + noise). Training mixes them.
The noise levels follow the user's own recording: half the corrected lines are 13 dB or more above the background, the
quietest 5 % about 8 dB. Volume itself doesn't matter: the model evens it out (Decision 250), so it isn't a condition.
"""
import json
import subprocess
import zlib
from pathlib import Path

import numpy as np

SR = 16000
CONDITIONS = ("clean", "echo", "noise", "quiet", "two", "far", "table")
VOICE_BELOW = {"two": (3, 10), "far": (10, 20)}  # dB
ABOVE_NOISE = {"noise": (8, 15), "quiet": (3, 8), "table": (5, 12)}  # dB


def level(x):
    """Loudness of the speech in dBFS: the mean of the louder half of 50 ms frames, so pauses don't count."""
    n = len(x) // 800
    if n == 0:
        return -90.0
    p = np.sort((x[: n * 800].reshape(n, 800).astype(np.float64) ** 2).mean(1))[n // 2:]
    return 10 * np.log10(max(p.mean(), 1e-9))


def convolve(x, h):
    """Echo by FFT in blocks, same length as x, lined up on the direct sound."""
    direct = int(np.argmax(np.abs(h)))
    h = h[: direct + SR].astype(np.float32)
    h = h / (np.sqrt((h[max(0, direct - 40): direct + 800] ** 2).sum()) + 1e-9)
    block = 1 << 16
    size = block + len(h)
    H = np.fft.rfft(h, size)
    out = np.zeros(len(x) + size, np.float32)
    for i in range(0, len(x), block):
        out[i: i + size] += np.fft.irfft(np.fft.rfft(x[i: i + block], size) * H, size)[:size].astype(np.float32)
    return out[direct: direct + len(x)]


def loop(noise, n, rng):
    if len(noise) < n:
        noise = np.tile(noise, n // len(noise) + 1)
    at = int(rng.integers(0, len(noise) - n + 1))
    return noise[at: at + n]


def apply(x, cond, seed, sounds, other=None, strength=None):
    """x treated as `cond`. sounds: Sounds; other: another speaker's audio for "two" and "far"."""
    rng = np.random.default_rng(zlib.crc32(f"{cond}|{seed}".encode()))
    y = x.astype(np.float32).copy()
    if cond in ("echo", "table"):
        y = convolve(y, sounds.pick("rirs", rng))
    if cond in VOICE_BELOW:
        o = loop(other, len(y), rng)
        y = y + o * 10 ** ((level(y) - rng.uniform(*(strength or VOICE_BELOW[cond])) - level(o)) / 20)
    if cond in ABOVE_NOISE:
        n = loop(sounds.pick("noises", rng), len(y), rng)
        y = y + n * 10 ** ((level(y) - rng.uniform(*(strength or ABOVE_NOISE[cond])) - level(n)) / 20)
    peak = np.abs(y).max() if len(y) else 0
    if peak > 0.99:
        y = y * (0.99 / peak)
    return (np.round(y * 32767) / 32768).astype(np.float32)  # a phone file has 16 bits


class Sounds:
    """Echoes and noises from an unpacked RIRS_NOISES folder, or made-up ones (for testing without it)."""

    def __init__(self, root=None, part="test"):
        self.lists, self.cache = {"rirs": [], "noises": []}, {}
        if root is None:
            return
        root = Path(root)
        rirs = sorted(p for p in root.rglob("*.wav") if "simulated_rirs" in p.parts and {"smallroom", "mediumroom"} & set(p.parts))
        noises = sorted(p for p in root.rglob("*.wav") if "pointsource_noises" in p.parts or ("isotropic" in str(p) and "noise" in p.name))
        # every fifth one is for testing, the rest for training: the model never meets a test room or noise in training
        self.lists = {k: [p for i, p in enumerate(v) if (i % 5 == 0) == (part == "test")] for k, v in (("rirs", rirs), ("noises", noises))}
        if not all(self.lists.values()):
            raise ValueError(f"no echoes or noises under {root}")

    def pick(self, kind, rng):
        if not self.lists[kind]:
            t = np.arange(SR // 3) / SR
            if kind == "rirs":
                h = rng.normal(0, 0.12, len(t)) * np.exp(-t / rng.uniform(0.03, 0.09))
                h[0] = 1.0
                return h.astype(np.float32)
            return np.cumsum(rng.normal(0, 1, SR * 5)).astype(np.float32) % 7 / 70 - 0.05
        p = self.lists[kind][int(rng.integers(len(self.lists[kind])))]
        if p not in self.cache:
            if len(self.cache) > 400:
                self.cache.clear()
            self.cache[p] = load(p)
        return self.cache[p]


def load(path):
    """Any audio file as 16 kHz mono float (first channel), through ffmpeg."""
    raw = subprocess.run(["ffmpeg", "-v", "error", "-nostdin", "-i", str(path), "-map", "0:a:0", "-af", "pan=mono|c0=c0",
                          "-ar", str(SR), "-f", "s16le", "-"], capture_output=True, check=True).stdout
    return np.frombuffer(raw, np.int16).astype(np.float32) / 32768.0
