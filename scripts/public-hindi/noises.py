"""How many words does a model write into noise? Every noise that training never uses (each fifth, harder.py), once each, no speech in it.

    python -I scripts/public-hindi/noises.py [model folder ...]      without a folder: today's model alone

60 of them (COUNT), each looped to 10 s; about two minutes per model with JOBS=2. "through the detector" is what the app does: only what Silero takes for speech is
recognised. "everything" gives the model the whole noise. A few voice-like noises make most of the words, so look at "noises with words"
too: one single noise in 18 calls once made a better model look worse (decision 973). Numbers only.
"""
import os
import sys
from multiprocessing import Pool
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent / "transcript-eval")]
SECONDS, DB = 10, (-32,)  # the model evens out loudness itself; only the detector sees it
MODELS = {}


def one(job):
    import replay
    from evaluate import words
    from harder import SR, level, load, loop
    path, folder = job
    if folder not in MODELS:
        if folder:
            replay.IC = Path(folder)
        MODELS[folder] = replay.Sherpa()
    rec, x = MODELS[folder], load(path)
    if level(x) < -90:
        return path, folder, None
    x = loop(x, SECONDS * SR, np.random.default_rng(1))
    said = lambda y: sum(len(words(w)) for w in [" ".join(w["w"] for w in rec.words(y))])
    x, near, all_ = x - x.mean(), 0, 0
    for db in DB:
        y = np.clip(x * 10 ** ((db - level(x)) / 20), -0.99, 0.99).astype(np.float32)
        near += sum(said(y[int(s * SR): int(e * SR)]) for s, e, *_ in replay.vad_pieces(y, replay.PHONE_VAD))
        all_ += said(y)
    return path, folder, (near, all_)


def main():
    from harder import Sounds
    folders = [""] + sys.argv[1:]
    files = [str(p) for p in Sounds(next(p for p in HERE.parents if (p / "speech-test" / "models").exists()) / "local-audio" / "public-hindi" / "unpacked" / "rirs", "test").lists["noises"]]
    files = [files[i] for i in sorted(np.random.default_rng(1).permutation(len(files))[: int(os.environ.get("COUNT", 60))])]
    got = {}
    with Pool(int(os.environ.get("JOBS", 2))) as pool:
        for f in folders:
            got.update({(p, f): n for p, f, n in pool.imap_unordered(one, [(p, f) for p in files], chunksize=4)})
            print(Path(f).name if f else "today", "done", flush=True)
    files = [p for p in files if got[p, ""] is not None]
    print(f"{len(files)} noises, {len(files) * SECONDS * len(DB) / 60:.0f} min")
    print("| model | through the detector: words | noises with words | most in one | everything: words | noises with words | most in one |\n" + "|---" * 7 + "|")
    for f in folders:
        cells = [Path(f).name if f else "today"]
        for k in (0, 1):
            n = np.array([got[p, f][k] for p in files])
            cells += [str(n.sum()), str((n > 0).sum()), str(n.max())]
        print("| " + " | ".join(cells) + " |")


if __name__ == "__main__":
    main()
