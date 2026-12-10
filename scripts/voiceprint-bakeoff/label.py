"""Voiceprint bake-off, step 2: replay SpeakerLabels.link + "Me" + foldMinor on a saved extract.
Importable: label(run, me_vec, link=0.6, same=0.8, me_th=0.5, fold=0.5) -> dict(talk, segs, me_sim, groups)."""
import struct
from collections import defaultdict
import numpy as np

OWN = 100_000
ME, UNK = 0, -1


def read_tvp(path):
    b = open(path, "rb").read()
    assert b[:4] == b"TVP1"
    n = struct.unpack("<i", b[4:8])[0]
    return np.array(struct.unpack(f"<{n}f", b[8:8 + 4 * n]), dtype=np.float32)


def cos(a, b):
    na, nb = np.linalg.norm(a), np.linalg.norm(b)
    return 0.0 if na == 0 or nb == 0 else float(a @ b / (na * nb))


def centroid(vs):
    return np.mean([v / (np.linalg.norm(v) or 1) for v in vs], axis=0)


def cluster(embs, threshold, cannot):
    n = len(embs)
    sim = [[cos(embs[i], embs[j]) for j in range(n)] for i in range(n)]
    groups = [[i] for i in range(n)]
    while len(groups) > 1:
        best, bi, bj = -2, -1, -1
        for i in range(len(groups)):
            for j in range(i + 1, len(groups)):
                if any(cannot(a, b) for a in groups[i] for b in groups[j]): continue
                avg = sum(sim[a][b] for a in groups[i] for b in groups[j]) / (len(groups[i]) * len(groups[j]))
                if avg > best: best, bi, bj = avg, i, j
        if best < threshold: break
        groups[bi] += groups[bj]; del groups[bj]
    out = [0] * n
    for g, ms in enumerate(groups):
        for m in ms: out[m] = g
    return out


def known_different(a, b):
    return a[0] == b[0] and a[1] < OWN and b[1] < OWN


def link(prints, first, me, link_th, same_th, me_th):
    keys = list(prints)
    embs = [prints[k] for k in keys]
    g = cluster(embs, link_th, lambda a, b: known_different(keys[a], keys[b]) and cos(embs[a], embs[b]) < same_th)
    groups = defaultdict(list)
    for i, gi in enumerate(g): groups[gi].append(i)
    me_group, me_sims = None, {}
    if me is not None:
        me_sims = {gi: cos(centroid([embs[i] for i in ms]), me) for gi, ms in groups.items()}
        ok = {gi: s for gi, s in me_sims.items() if s >= me_th}
        me_group = max(ok, key=ok.get) if ok else None
    others = sorted([gi for gi in groups if gi != me_group], key=lambda gi: min(first.get(keys[i], 1e18) for i in groups[gi]))
    num = {gi: i + 1 for i, gi in enumerate(others)}
    labels = {keys[i]: (ME if g[i] == me_group else num[g[i]]) for i in range(len(keys))}
    return labels, me_sims, me_group, groups, keys


def cutoff(total, min_talk=20.0, min_share=0.1, long_share=0.02, cap=60.0):
    return min(min_share * total, max(min_talk, min(long_share * total, cap)))


def fold_minor(segs, pof, fold_th):
    talk = defaultdict(float)
    for s, e, k in segs:
        if k != UNK: talk[k] += e - s
    c = cutoff(sum(talk.values()))
    main = {k for k, v in talk.items() if k == ME or v >= c}
    if not any(k != ME for k in main): return segs
    new = {}
    for k in set(talk) - main:
        p = pof.get(k)
        best = max(((m, cos(p, pof[m])) for m in main if m in pof), key=lambda x: x[1], default=None) if p is not None else None
        new[k] = best[0] if best and best[1] >= fold_th else UNK
    folded = [(s, e, new.get(k, k)) for s, e, k in segs]
    order = []
    for s, e, k in sorted(folded):
        if k not in (ME, UNK) and k not in order: order.append(k)
    num = {k: i + 1 for i, k in enumerate(order)}
    return [(s, e, num.get(k, k)) for s, e, k in folded]


def label(run, me, link_th=0.6, same_th=0.8, me_th=0.5, fold_th=0.5):
    labels, me_sims, me_group, groups, keys = link(run["prints"], run["first"], me, link_th, same_th, me_th)
    segs = [(s, e, labels.get(k, UNK) if k is not None else UNK) for s, e, k in run["pieces"]]
    by = defaultdict(list)
    for k, v in run["prints"].items(): by[labels[k]].append(v)
    pof = {lab: centroid(vs) for lab, vs in by.items()}
    segs = fold_minor(segs, pof, fold_th)
    talk = defaultdict(float)
    for s, e, k in segs: talk[k] += e - s
    best_me = max(me_sims.values()) if me_sims else None
    return dict(talk=dict(talk), segs=segs, me_best=best_me, me_found=me_group is not None)


def describe(res):
    t = res["talk"]
    order = sorted(t, key=lambda k: (k != ME, k == UNK, -t[k]))
    names = {ME: "Me", UNK: "?"}
    return ", ".join(f"{names.get(k, k)}={t[k]:.0f}s" for k in order)


def count(res):
    """(has Me, number of other labelled speakers)."""
    t = res["talk"]
    return (ME in t, len([k for k in t if k not in (ME, UNK)]))
