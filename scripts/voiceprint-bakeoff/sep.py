"""Threshold-free separation test. Reference speaker segments (fixed, from today's pipeline at
diarization 0.8, which decision 222 / the phone check agree with) are embedded by every model.
Measures, per recording:
  - pair AUC: P(a same-speaker pair of 1.5-6 s pieces scores higher than a different-speaker pair)
  - EER on those pairs
  - centroid gap: within-speaker (odd vs even pieces) minus between-speaker similarity
  - enrolment: stand-in enrolment vs each speaker's centroid
Usage: sep.py OUT.json MODEL.onnx[=tag] ...  (reads W/ref-*.pkl made by make_ref)"""
import json, pickle, sys, time
from pathlib import Path
import numpy as np
sys.path.insert(0, r"C:\Users\Shubham\Desktop\second\speech-test")
import run_test as rt  # noqa: E402
import sherpa_onnx  # noqa: E402

W = Path(r"C:\Users\Shubham\Desktop\second\local-audio\voiceprint-2026-12-10")
SR = 16000
out = sys.argv[1]
refs = {p.stem[4:]: pickle.load(open(p, "rb")) for p in sorted(W.glob("ref-*.pkl"))}
audio = {k: rt.load_audio(Path(r["audio"])) for k, r in refs.items()}
enr = {n: rt.load_audio(W / f"enroll-from-{n}.wav") for n in ("brothers", "friend")}


def norm(v): return v / (np.linalg.norm(v) or 1)


res = {}
for arg in sys.argv[2:]:
    model, tag = arg.split("=")
    ex = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=model, num_threads=4))

    def emb(x):
        s = ex.create_stream(); s.accept_waveform(SR, x); s.input_finished()
        return norm(np.array(ex.compute(s), dtype=np.float64))

    e_vec = {n: emb(np.concatenate([c.samples for c in rt.speech_chunks(x)])) for n, x in enr.items()}
    res[tag] = {}
    for rec, r in refs.items():
        x = audio[rec]
        pieces = []  # (speaker, vec)
        for s, e, k in r["segs"]:
            t = s
            while e - t >= 1.5:
                u = min(e, t + 6.0)
                if e - u < 1.5: u = e if e - t <= 9 else u
                pieces.append((k, emb(x[int(t * SR):int(u * SR)]))); t = u
        spk = sorted({k for k, _ in pieces})
        V = np.array([v for _, v in pieces]); L = np.array([k for k, _ in pieces])
        S = V @ V.T
        iu = np.triu_indices(len(V), 1)
        same = S[iu][L[iu[0]] == L[iu[1]]]; diff = S[iu][L[iu[0]] != L[iu[1]]]
        # AUC via ranks
        allv = np.concatenate([same, diff]); ranks = allv.argsort().argsort() + 1
        auc = (ranks[:len(same)].sum() - len(same) * (len(same) + 1) / 2) / (len(same) * len(diff))
        ths = np.unique(allv); best = (1, 0)
        for th in ths[:: max(1, len(ths) // 400)]:
            far = (diff >= th).mean(); frr = (same < th).mean()
            if abs(far - frr) < best[0]: best = (abs(far - frr), (far + frr) / 2)
        cents, within = {}, {}
        for k in spk:
            vs = V[L == k]; cents[k] = norm(vs.mean(0))
            within[k] = float(norm(vs[0::2].mean(0)) @ norm(vs[1::2].mean(0))) if len(vs) >= 4 else None
        between = {f"{a}-{b}": float(cents[a] @ cents[b]) for i, a in enumerate(spk) for b in spk[i + 1:]}
        other_enrol = "brothers" if rec == "friend" else "friend"
        res[tag][rec] = dict(n_pieces=len(V), secs={str(k): float(sum(e - s for s, e, kk in r["segs"] if kk == k)) for k in spk},
                             auc=float(auc), eer=float(best[1]), same_mean=float(same.mean()), diff_mean=float(diff.mean()),
                             diff_p95=float(np.percentile(diff, 95)), same_p05=float(np.percentile(same, 5)),
                             within=within, between=between,
                             enrol={str(k): float(e_vec[other_enrol] @ cents[k]) for k in spk}, enrol_from=other_enrol)
        print(tag, rec, f"AUC {auc:.3f} EER {best[1]:.3f} between {between}", flush=True)
    res[tag]["enrol_cross"] = float(e_vec["brothers"] @ e_vec["friend"])
json.dump(res, open(out, "w"), indent=1)
