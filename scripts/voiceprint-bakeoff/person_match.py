"""People pages: threshold for "Sounds like <person>?" suggestions (CAM++, phone rules).
A speaker's voiceprint in one conversation = CAM++ of their longest lines (each >= 1 s), longest first,
taken while the total is under 30 s (ConversationTranscriber.takeUpTo), L2-normalised. A person's centroid
= mean of their per-conversation voiceprints, re-normalised. Score = cosine. Suggest the best person if
score >= T and it beats the second-best by >= M.
Who spoke when: W/ref-brothers.pkl, ref-friend.pkl, ref-family.pkl (make_ref.py), English from
W/pkl/cam-english.pkl labelled at diarization 0.8; the five strangers from their five source clips.
The family recording is also cut into halves and into 4 windows, each treated as its own conversation.
Usage: person_match.py [--min-secs=N] OUT_DIR ENGLISH_AUDIO FIVE_CLIP1 ... FIVE_CLIP5
  (writes OUT_DIR/report[-minN].md and scores[-minN].json; --min-secs drops voiceprints made from less than N s)"""
import itertools, json, pickle, sys
from collections import defaultdict
from pathlib import Path
import numpy as np

sys.path.insert(0, r"C:\Users\Shubham\Desktop\second\speech-test")
import run_test as rt  # noqa: E402
import sherpa_onnx  # noqa: E402
sys.path.insert(0, str(Path(__file__).resolve().parent))
from label import label, read_tvp, UNK  # noqa: E402

A = Path(r"C:\Users\Shubham\Desktop\second\local-audio")
W = A / "voiceprint-2026-12-10"
SR = 16000
MIN_LINE, VP_SECONDS = 1.0, 30.0
TS = [round(0.40 + 0.05 * i, 2) for i in range(11)]
MS = [0.0, 0.05, 0.10]

args = sys.argv[1:]
MIN_SECS = 0.0
if args[0].startswith("--min-secs="): MIN_SECS = float(args.pop(0).split("=")[1])
SUFFIX = f"-min{MIN_SECS:g}" if MIN_SECS else ""
out_dir = Path(args[0]); english_path = Path(args[1]); five_paths = [Path(p) for p in args[2:]]
out_dir.mkdir(parents=True, exist_ok=True)
ex = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(
    model=str(rt.MODELS / "speaker-embedding" / "campplus_en_voxceleb.onnx"), num_threads=2))


def norm(v): return v / (np.linalg.norm(v) or 1)


def emb(x):
    s = ex.create_stream(); s.accept_waveform(SR, x); s.input_finished()
    return norm(np.array(ex.compute(s), dtype=np.float64)) if ex.is_ready(s) else None


def voiceprint(audio, lines):
    """Phone rule: longest lines first (skip < 1 s), keep taking while total < 30 s."""
    keep, tot = [], 0.0
    for s, e in sorted([l for l in lines if l[1] - l[0] >= MIN_LINE], key=lambda l: -(l[1] - l[0])):
        if tot >= VP_SECONDS: break
        keep.append((s, e)); tot += e - s
    if not keep: return None
    x = np.concatenate([audio[int(s * SR):int(e * SR)] for s, e in keep])
    if len(x) < max(SR, MIN_SECS * SR): return None
    v = emb(x)
    return None if v is None else dict(vec=v, secs=len(x) / SR, n=len(keep),
                                       talk=sum(e - s for s, e in lines))


# ---- sources: (audio, [(start, end, identity)]) ----
me_enrol = read_tvp(A / "qa-voice-test1" / "me.voiceprint.2026-12-07")
ME_ENROL = norm(me_enrol.astype(np.float64))
src = {}
for rec, names in [("brothers", {0: "me", 1: "brother"}), ("friend", {0: "me", 1: "friend"})]:
    r = pickle.load(open(W / f"ref-{rec}.pkl", "rb"))
    src[rec] = (rt.load_audio(Path(r["audio"])), [(s, e, names[k]) for s, e, k in r["segs"]])
D = pickle.load(open(W / "pkl" / "cam-english.pkl", "rb"))
src["english"] = (rt.load_audio(english_path),
                  [(s, e, "me" if k == 0 else f"eng{k}") for s, e, k in label(D["runs"][0.8], me_enrol)["segs"] if k != UNK])
fam = pickle.load(open(W / "ref-family.pkl", "rb"))
fam_audio = rt.load_audio(Path(fam["audio"]))
fam_len = len(fam_audio) / SR
five = []
for i, p in enumerate(five_paths):
    x = rt.load_audio(p)
    five.append((x, [(c.start, c.end) for c in rt.speech_chunks(x)], f"stranger{i + 1}"))


def fam_name(k, s3):
    return {0: "me", 1: "fam1", 2: "fam2", 3: "me" if s3 == "me" else "fam3"}[k]


def fam_parts(split):
    if split == "whole": return lambda s, e: "family"
    if split == "halves": return lambda s, e: "famA" if (s + e) / 2 < fam_len / 2 else "famB"
    q = fam_len / 4
    return lambda s, e: f"famW{min(3, int((s + e) / 2 // q)) + 1}"


_cache = {}


def vp_cached(key, audio, lines):
    if key not in _cache: _cache[key] = voiceprint(audio, lines)
    return _cache[key]


def build(split, s3):
    """conversation -> identity -> voiceprint dict"""
    convs = {}
    for rec in ("brothers", "friend", "english"):
        audio, segs = src[rec]
        by = defaultdict(list)
        for s, e, who in segs: by[who].append((s, e))
        convs[rec] = {who: v for who, ls in by.items() if (v := vp_cached((rec, who), audio, ls))}
    convs["five"] = {name: v for x, ls, name in five if (v := vp_cached(("five", name), x, ls))}
    part = fam_parts(split)
    by = defaultdict(lambda: defaultdict(list))
    for s, e, k in fam["segs"]:
        by[part(s, e)][fam_name(k, s3)].append((s, e))
    for c, d in sorted(by.items()):
        convs[c] = {who: v for who, ls in d.items() if (v := vp_cached((split, s3, c, who), fam_audio, tuple(ls)))}
    return convs


def centroid(vs): return norm(np.mean(vs, axis=0))


def pair_trials(convs, k):
    """Every (person centroid from k conversations, speaker in another conversation) pair."""
    ids = sorted({p for d in convs.values() for p in d})
    out = []
    for P in ids:
        mine = [c for c in convs if P in convs[c]]
        if k == "all":
            sets = [(tuple(x for x in mine if x != c), c) for c in convs]
            sets = [(S, c) for S, c in sets if S]
        else:
            sets = [(S, c) for S in itertools.combinations(mine, k) for c in convs if c not in S]
        for S, c in sets:
            cen = centroid([convs[x][P]["vec"] for x in S])
            for Q, v in convs[c].items():
                out.append(dict(kind="same" if Q == P else "diff", P=P, S=list(S), c=c, Q=Q,
                                score=float(cen @ v["vec"]), secs=v["secs"]))
    return out


def gallery_trials(convs, k, phone=False):
    """For each conversation: named people = everyone heard elsewhere; centroid from all their other
    conversations (k='all') or from one of them (k=1, every choice enumerated). phone=True: 'me' is not a
    named person (the phone never suggests Me); me_s = score to the user's real 7 Dec enrolment voiceprint,
    for the optional "Me blocks" rule."""
    out = []
    for c in convs:
        avail = {}
        me_cen = ME_ENROL
        for P in {p for x, d in convs.items() if x != c for p in d} - ({"me"} if phone else set()):
            others = [x for x in convs if x != c and P in convs[x]]
            avail[P] = [tuple(others)] if k == "all" else [(x,) for x in others]
        people = sorted(avail)
        for choice in itertools.product(*[avail[P] for P in people]):
            cens = {P: centroid([convs[x][P]["vec"] for x in S]) for P, S in zip(people, choice)}
            for Q, v in convs[c].items():
                sc = sorted(((float(cen @ v["vec"]), P) for P, cen in cens.items()), reverse=True)
                out.append(dict(c=c, Q=Q, known=Q in cens, best=sc[0][1], s1=sc[0][0],
                                s2=sc[1][0] if len(sc) > 1 else None, secs=v["secs"],
                                me_s=float(me_cen @ v["vec"]) if me_cen is not None else None))
    return out


def gal_table(g, me_blocks=False):
    """me_blocks: Me's voiceprint also counts as a competitor in the margin (never suggested)."""
    rows = []
    for M in MS:
        for T in TS:
            ok = wrong = wrong_me = 0
            for t in g:
                if t["s1"] >= T and (t["s2"] is None or t["s1"] - t["s2"] >= M) and \
                        not (me_blocks and t["me_s"] is not None and t["s1"] - t["me_s"] < max(M, 1e-9)):
                    if t["known"] and t["best"] == t["Q"]: ok += 1
                    else:
                        wrong += 1; wrong_me += t["Q"] == "me"
            rows.append((M, T, ok, sum(t["known"] for t in g), wrong, len(g), wrong_me))
    return rows


def pair_table(p):
    same = [t["score"] for t in p if t["kind"] == "same"]; diff = [t["score"] for t in p if t["kind"] == "diff"]
    return [(T, sum(s >= T for s in same), len(same), sum(s >= T for s in diff), len(diff)) for T in TS]


def rec_of(c): return "family" if c.startswith("fam") else c


def session(t):
    """cross = centroid built only from other recordings; same = only from the same recording; mixed."""
    srcs = {rec_of(x) == rec_of(t["c"]) for x in t["S"]}
    return "cross" if srcs == {False} else "same" if srcs == {True} else "mixed"


POOL = {}


def cat(P, Q):
    f = lambda x: "stranger" if x.startswith("stranger") else x  # noqa: E731
    return " vs ".join(sorted({f(P), f(Q)})) if f(P) != f(Q) else f"{f(P)} vs {f(P)} (other stranger)"


L = []
J = {}
L.append("# People pages: similarity threshold for \"Sounds like <person>?\" (CAM++, 15 Dec)\n")
if MIN_SECS: L.append(f"**Variant: voiceprints from less than {MIN_SECS:g} s of audio are dropped (not used, not scored).**\n")
L.append("Phone rules mirrored: per-conversation voiceprint = CAM++ of the speaker's longest lines (>= 1 s), "
         "longest first, taken while the total is < 30 s (same as `takeUpTo`), L2-normalised; centroid = mean of "
         "normalised per-conversation voiceprints, re-normalised; score = cosine; suggest best if >= T and "
         "best - second >= M.\n")
L.append("Conversations: brothers (me + brother), friend (me + friend), english (me only), five (5 public strangers, "
         "one source clip each, 4.7-12.5 s), family (42 min, phone labels: 0 = me, 1 = fam1, 2 = fam2, 3 = 'Speaker 3'). "
         "The family recording is used whole, as 2 halves, or as 4 windows of ~10.7 min, each its own conversation. "
         "'s3=me': Speaker 3 counted as me (main); 's3=sep': Speaker 3 counted as a separate person 'fam3'.\n")
L.append("'me' is treated as a named person here so that it gives same-person trials across recordings; on the "
         "phone 'Me' speakers are never scored.\n")

main_diff_max = []
for s3 in ("me", "sep"):
    for split in ("whole", "halves", "windows"):
        convs = build(split, s3)
        tag = f"{split}, s3={s3}"
        J[tag] = {}
        L.append(f"\n## {tag}\n")
        L.append("Voiceprints (seconds of audio used / speaker's total talk):  " + "; ".join(
            f"{c}: " + ", ".join(f"{q} {v['secs']:.0f}/{v['talk']:.0f}s" for q, v in sorted(d.items())) for c, d in convs.items()) + "\n")
        for k in (1, 2, "all"):
            p = pair_trials(convs, k)
            J[tag][f"pairs_k{k}"] = p
            if s3 == "me":
                for t in p: POOL[(t["P"], tuple(t["S"]), t["c"], t["Q"])] = t
            same = sorted([t for t in p if t["kind"] == "same"], key=lambda t: t["score"])
            diff = sorted([t for t in p if t["kind"] == "diff"], key=lambda t: -t["score"])
            if not same and not diff: continue
            if s3 == "me": main_diff_max.append((diff[0]["score"], tag, k, diff[0]))
            L.append(f"\n### Pair trials, centroid from {k} conversation(s){' (all others)' if k == 'all' else ''}: "
                     f"{len(same)} same-person, {len(diff)} different-person\n")
            L.append("| T | same-person >= T | different-person >= T |\n|---|---|---|")
            for T, a, n, b, m in pair_table(p): L.append(f"| {T:.2f} | {a}/{n} | {b}/{m} |")
            if same:
                L.append(f"\nSame-person scores (lowest first): " + ", ".join(
                    f"{t['score']:.3f} ({t['Q']}: {'+'.join(t['S'])} -> {t['c']}, {t['secs']:.0f}s)" for t in same))
            L.append(f"\nTop different-person scores: " + ", ".join(
                f"{t['score']:.3f} ({t['P']}[{'+'.join(t['S'])}] vs {t['Q']}@{t['c']}, {t['secs']:.0f}s)" for t in diff[:12]))
            if k == "all":
                L.append("\nAll different-person scores, highest first: " + ", ".join(
                    f"{t['score']:.2f} {t['P']}~{t['Q']}@{t['c']}" for t in diff))
            worst = {}
            for t in diff:
                cc = cat(t["P"], t["Q"])
                if cc not in worst or t["score"] > worst[cc]["score"]: worst[cc] = t
            L.append("\nHighest different-person score per pair of identities: " + "; ".join(
                f"{cc} {t['score']:.3f}" for cc, t in sorted(worst.items(), key=lambda x: -x[1]["score"])) + "\n")
        for k in ("all", 1):
            g = gallery_trials(convs, k)
            J[tag][f"gallery_k{k}"] = g
            L.append(f"\n### Gallery simulation (named people = everyone heard in other conversations; centroid from "
                     f"{'all their other conversations' if k == 'all' else 'one other conversation, every choice'}): "
                     f"{len(g)} speaker trials, {sum(t['known'] for t in g)} with the person named\n")
            L.append("| M | T | right suggestions (recall) | wrong suggestions |\n|---|---|---|---|")
            for M, T, ok, n, wr, tot, _ in gal_table(g): L.append(f"| {M:.2f} | {T:.2f} | {ok}/{n} | {wr}/{tot} |")
        for k in ("all", 1):
            g = gallery_trials(convs, k, phone=True)
            J[tag][f"phone_gallery_k{k}"] = g
            L.append(f"\n### Phone-like gallery ('me' never suggested; 'me' speakers stand in for a split-off Me), "
                     f"centroid from {'all other conversations' if k == 'all' else 'one other conversation, every choice'}: "
                     f"{len(g)} speaker trials, {sum(t['known'] for t in g)} with the person named, "
                     f"{sum(t['Q'] == 'me' for t in g)} of them 'me'\n")
            L.append("| M | T | right (recall) | wrong (of which on 'me') | with Me blocking (enrolment within M of best blocks): right | wrong (on 'me') |\n|---|---|---|---|---|---|")
            for a, b in zip(gal_table(g), gal_table(g, me_blocks=True)):
                L.append(f"| {a[0]:.2f} | {a[1]:.2f} | {a[2]}/{a[3]} | {a[4]}/{a[5]} ({a[6]}) | {b[2]}/{b[3]} | {b[4]}/{b[5]} ({b[6]}) |")

# Gallery results summed over the three s3=me set-ups (whole, halves, windows) and both centroid choices
L.append("\n## Gallery simulations summed over all s3=me set-ups (whole + halves + windows; k = all + 1)\n")
L.append("| M | T | named-in-gallery: right | wrong | phone-like: right | wrong | phone-like + Me blocking: right | wrong |\n|---|---|---|---|---|---|---|---|")
tabs = defaultdict(lambda: [0] * 9)
for tag, d in J.items():
    if not tag.endswith("s3=me"): continue
    for k in ("all", 1):
        for i, rows in enumerate((gal_table(d[f"gallery_k{k}"]), gal_table(d[f"phone_gallery_k{k}"]),
                                  gal_table(d[f"phone_gallery_k{k}"], me_blocks=True))):
            for M, T, ok, n, wr, tot, wme in rows:
                r = tabs[(M, T)]; r[3 * i] += ok; r[3 * i + 1] += n; r[3 * i + 2] += wr
for (M, T), r in sorted(tabs.items()):
    L.append(f"| {M:.2f} | {T:.2f} | {r[0]}/{r[1]} | {r[2]} | {r[3]}/{r[4]} | {r[5]} | {r[6]}/{r[7]} | {r[8]} |")
gtot = {i: sum(len(d[f"{g}_k{k}"]) for tag, d in J.items() if tag.endswith("s3=me") for k in ("all", 1))
        for i, g in ((0, "gallery"), (1, "phone_gallery"))}
L.append(f"\n(speaker trials: named-in-gallery {gtot[0]}, phone-like {gtot[1]}; trials repeat across set-ups and choices, "
         "so they are not independent)\n")

# Pooled, de-duplicated pair trials (s3=me), split by where the centroid came from
L.append("\n## Pooled pair trials over all s3=me set-ups (whole, halves, windows; k = 1, 2, all), de-duplicated\n")
L.append("'cross' = centroid only from other recordings (other day / place / phone position), 'same' = only from "
         "other parts of the same family recording (same day), 'mixed' = both. 'phone' = drops trials whose centroid "
         "is 'me' (the phone never suggests Me), keeping 'me' speakers as a stand-in for a split-off, unrecognised Me.\n")
L.append("| T | " + " | ".join(f"{g} same | {g} diff" for g in ("cross", "same", "mixed", "all", "phone")) + " |\n|" + "---|" * 11)
groups = {g: [t for t in POOL.values() if session(t) == g] for g in ("cross", "same", "mixed")}
groups["all"] = list(POOL.values()); groups["phone"] = [t for t in POOL.values() if t["P"] != "me"]
for T in TS:
    cells = []
    for g, ts in groups.items():
        sm = [t for t in ts if t["kind"] == "same"]; df = [t for t in ts if t["kind"] == "diff"]
        cells += [f"{sum(t['score'] >= T for t in sm)}/{len(sm)}", f"{sum(t['score'] >= T for t in df)}/{len(df)}"]
    L.append(f"| {T:.2f} | " + " | ".join(cells) + " |")
for g, ts in groups.items():
    sm = sorted([t for t in ts if t["kind"] == "same"], key=lambda t: t["score"])
    df = sorted([t for t in ts if t["kind"] == "diff"], key=lambda t: -t["score"])
    f = lambda t: f"{t['score']:.3f} {t['P']}[{'+'.join(t['S'])}] vs {t['Q']}@{t['c']} ({t['secs']:.0f}s)"  # noqa: E731
    L.append(f"\n- {g}: lowest same-person {f(sm[0]) if sm else '-'}; highest different-person "
             + "; ".join(f(t) for t in df[:5]))
J["pooled"] = list(POOL.values())

# Whole-recording voiceprint matrix (who looks like whom)
convs = build("whole", "sep")
items = [(f"{q}@{c}", v["vec"]) for c, d in convs.items() for q, v in sorted(d.items())]
L.append("\n## Whole-recording voiceprints, all pairs (s3=sep)\n")
L.append("| | " + " | ".join(n for n, _ in items) + " |\n|" + "---|" * (len(items) + 1))
for n, v in items: L.append(f"| {n} | " + " | ".join(f"{v @ w:.2f}" for _, w in items) + " |")
main_diff_max.sort(key=lambda x: -x[0])
L.append(f"\n## Highest different-person score over every s3=me set-up: {main_diff_max[0][0]:.3f} "
         f"({main_diff_max[0][3]['P']} centroid vs {main_diff_max[0][3]['Q']}@{main_diff_max[0][3]['c']}, "
         f"{main_diff_max[0][1]}, k={main_diff_max[0][2]})\n")
(out_dir / f"report{SUFFIX}.md").write_text("\n".join(L), encoding="utf-8")
json.dump(J, open(out_dir / f"scores{SUFFIX}.json", "w"), indent=0)
print("written", out_dir / f"report{SUFFIX}.md", "max diff", main_diff_max[0][:3])
