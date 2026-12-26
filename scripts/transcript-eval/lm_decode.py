#!/usr/bin/env python3
"""CTC beam search with a small personal language model and word boosting, on the PC (decisions 780-).

  python -I scripts/transcript-eval/lm_decode.py <work dir> <db copy dir> <car eval dir> <config> [<config> ...]

<work dir> (private, under local-audio/) holds cache/car.npz and cache/talk.npz from lm_cache.py, the eval folder
talk/, and gets runs/<set>/<config>/ and results.jsonl. A config is comma-separated key=value:
  beam=16      beam width; "greedy" alone = best token per frame (today's decoder)
  lm=none|own|own+auto|block|cheat     what the language model learns from (always another conversation's text,
               except the last two, which are ceilings, not candidates):
     own       lines you corrected in OTHER conversations + typed and voice notes + other conversations' fixes
     own+auto  own + the uncorrected transcripts of the other conversations
     public    general Hindi from the file in LM_PUBLIC, nothing personal
     block     own + this conversation's corrected lines, except the fifth of it being decoded
     cheat     own + this conversation's corrected lines, the answers themselves
  order=3      word n-gram order (0 = letters only: a character 5-gram spells every word)
  a=0.3 b=8    each finished word scores a * (ln P(word) + b)
  cap=0        if set, no word counts as less likely than ln P = -cap (an unseen word is then barely punished)
  names=0      bonus (nats) for a word in the boost list: People names + the words of other conversations' fixes
  allfix=1     boost list also gets the fixes learnt from the conversation being scored (a ceiling again)

Corrections are in Roman letters and the model writes Devanagari, so the language model works on the app's own
comparison key (WordAlign.key: loose Roman spelling), ported below; `check_keys` compares the port with the Kotlin.
Notes 12 and 104 are the same recording and always left out together.
"""
import json
import math
import os
import re
import sqlite3
import sys
import time
import unicodedata
from collections import Counter, defaultdict
from functools import lru_cache
from multiprocessing import Pool
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
NEG = -1e30
SAME_RECORDING = {"car": (12, 104), "talk": (79,)}
MAIN_NOTE = {"car": 12, "talk": 79}
FRAME_S = 0.04

# ---------- Romanizer.romanizeWord + LooseRoman.key + WordAlign.key, ported ----------
CONS = dict(zip("कखगघङचछजझञटठडढणतथदधनपफबभमयरलवशषसह",
                "k kh g gh n ch chh j jh n t th d dh n t th d dh n p ph b bh m y r l v sh sh s h".split()))
NUKTA_CONS = {"क": "q", "ख": "kh", "ग": "g", "ज": "z", "ड": "d", "ढ": "dh", "फ": "f", "य": "y"}
VOW = {"अ": "a", "आ": "aa", "इ": "i", "ई": "ee", "उ": "u", "ऊ": "oo", "ऋ": "ri", "ए": "e", "ऐ": "ai", "ओ": "o",
       "औ": "au", "ऑ": "o", "ऍ": "e"}
SIGN = {"ा": "aa", "ि": "i", "ी": "ee", "ु": "u", "ू": "oo", "ृ": "ri", "े": "e", "ै": "ai", "ो": "o", "ौ": "au",
        "ॉ": "o", "ॅ": "e"}
SHORT = {"aa": "a", "ee": "i", "oo": "u"}
COMMON = {"है": "hai", "हैं": "hain", "में": "mein", "मैं": "main", "नहीं": "nahi", "क्या": "kya", "हम": "hum", "यह": "yeh",
          "वह": "woh", "और": "aur", "हाँ": "haan", "हां": "haan", "तो": "toh", "कुछ": "kuch", "अच्छा": "accha", "हूँ": "hoon",
          "हूं": "hoon", "एक": "ek", "भी": "bhi"}
WORD = re.compile(r"\[unclear]|(?:[^\W_]|[\u0900-\u0903\u093a-\u094f\u0951-\u0957\u0962\u0963'])+", re.I)
DEV = re.compile("[\u0900-\u0963\u0971-\u097f]+")


def romanize_word(w):
    if w in COMMON:
        return COMMON[w]
    units, i = [], 0  # [consonant, vowel, silent kind, nasal]
    while i < len(w):
        ch = w[i]
        if ch in CONS:
            r = CONS[ch]
            if i + 1 < len(w) and w[i + 1] == "\u093c":
                r = NUKTA_CONS.get(ch, r)
                i += 1
            units.append([r, "a", True, ""])
        elif ch in SIGN and units:
            units[-1][1:3] = [SIGN[ch], False]
        elif ch == "\u094d" and units:
            units[-1][1:3] = ["", False]
        elif ch in "\u0902\u0901" and units:
            units[-1][3] = "n"
        elif ch == "\u0903" and units:
            units[-1][3] += "h"
        elif ch in VOW:
            units.append(["", VOW[ch], False, ""])
        elif ch != "\u093c":
            units.append([ch, "", False, ""])
        i += 1
    for k in range(len(units) - 1, -1, -1):
        u = units[k]
        if not u[2] or u[3]:
            continue
        if k == len(units) - 1:
            if k > 0:
                u[1] = ""
        elif k > 0 and units[k - 1][1] and units[k + 1][0] and units[k + 1][1]:
            u[1] = ""
    if units and units[-1][0]:
        units[-1][1] = SHORT.get(units[-1][1], units[-1][1])
    return "".join(c + v + n for c, v, _, n in units)


def collapse(s, letters_only=True):
    out = []
    for c in s:
        if out and out[-1] == c and (("a" <= c <= "z") if letters_only else not c.isdigit()):
            continue
        out.append(c)
    return "".join(out)


@lru_cache(maxsize=None)
def key(word):
    if word.lower() == "[unclear]":
        return "[unclear]"
    s = DEV.sub(lambda m: romanize_word(unicodedata.normalize("NFC", m.group())).lower(), word).lower()
    out, k = [], 0
    at = lambda i: s[i] if i < len(s) else " "
    while k < len(s):
        c = s[k]
        if c == "c" and at(k + 1) == "c" and at(k + 2) == "h":
            out.append("ch"); k += 3
        elif c == "c" and at(k + 1) == "h":
            out.append("ch"); k += 3 if at(k + 2) == "h" else 2
        elif c == "p" and at(k + 1) == "h":
            out.append("f"); k += 2
        elif c == "e" and at(k + 1) == "e":
            out.append("i"); k += 2
        elif c == "o" and at(k + 1) == "o":
            out.append("u"); k += 2
        elif c == "a" and at(k + 1) == "i" and at(k + 2) == "n" and "a" <= at(k + 3) <= "z" and at(k + 3) not in "aeiou":
            out.append("an"); k += 3
        else:
            out.append({"c": "k", "w": "v", "z": "j", "q": "k"}.get(c, c)); k += 1
    r = "".join(ch for ch in collapse("".join(out)) if ch.isalnum())
    r = r.replace("ay", "e").replace("ey", "e").replace("ai", "e")
    r = {"nhi": "nahi", "nahin": "nahi", "nhin": "nahi"}.get(r, r)
    if len(r) > 2 and r[-1] == "h" and r[-2] in "aeiou":
        r = r[:-1]
    return collapse(r, letters_only=False)


def keys(text):
    return [k for k in (key(w) for w in WORD.findall(text)) if k and k != "[unclear]"]


# ---------- what the model may learn from ----------

def corpus(db_dir, scored, lm):
    """(sentences as key lists, boost keys, own-conversation boost keys, blocks) for scoring conversation `scored`."""
    con = sqlite3.connect(f"file:{(Path(db_dir) / 'trace.db').as_posix()}?mode=ro", uri=True)
    con.row_factory = sqlite3.Row
    out_ids = SAME_RECORDING[scored]
    ph = ",".join("?" * len(out_ids))
    sents = [r[0] for r in con.execute(f"SELECT correctedText FROM conversation_segments WHERE correctedBy=1 AND noteId NOT IN ({ph})", out_ids)]
    notes = [r[0] for r in con.execute("SELECT text FROM notes WHERE type IN ('TEXT','VOICE')")]
    own = [(r[0], r[1], r[2]) for r in con.execute(
        "SELECT correctedText,startMs,endMs FROM conversation_segments WHERE correctedBy=1 AND noteId=? ORDER BY startMs", (MAIN_NOTE[scored],))]
    # a typed note that quotes the scored conversation (6 words in a row) would leak: drop those notes
    grams = set()
    for t, _, _ in own:
        k = keys(t)
        grams |= {tuple(k[i:i + 6]) for i in range(len(k) - 5)}
    clean = []
    for n in notes:
        k = keys(n)
        if not any(tuple(k[i:i + 6]) in grams for i in range(len(k) - 5)):
            clean += n.splitlines()
    dropped = sum(1 for n in notes if any(tuple(keys(n)[i:i + 6]) in grams for i in range(len(keys(n)) - 5)))
    sents += clean
    # a fix belongs to the conversation whose correction was saved at the same moment
    ev = [(r[0], r[1]) for r in con.execute("SELECT createdAt,noteId FROM correction_events WHERE beforeText <> afterText")]  # not "this line is right" (910)
    other, mine = set(), set()
    for r in con.execute("SELECT toText,createdAt FROM fixes"):
        note = min(ev, key=lambda e: abs(e[0] - r["createdAt"]))[1]
        (mine if note in out_ids else other).update(k for k in keys(r["toText"]) if len(k) >= 3)
        if note not in out_ids:
            sents.append(r["toText"])
    people = {k for r in con.execute("SELECT name FROM people") for k in keys(r["name"]) if len(k) >= 3}
    sents += [r[0] for r in con.execute("SELECT name FROM people")]
    if lm == "public":  # general Hindi only (LM_PUBLIC: a file with one sentence per line), nothing of the user's (945)
        sents = Path(os.environ["LM_PUBLIC"]).read_text(encoding="utf-8").splitlines()
    if lm == "own+auto":
        sents += [r[0] for r in con.execute(
            f"SELECT s.text FROM conversation_segments s JOIN notes n ON n.id=s.noteId WHERE s.correctedBy IS NOT 1 "
            f"AND s.noteId NOT IN ({ph}) AND n.language IS NULL", out_ids)]
    return [keys(s) for s in sents], people | other, mine, own, dropped


class NGram:
    """Word n-gram, interpolated Witten-Bell, backing off to letters: a character 5-gram spells any unseen word."""

    def __init__(self, sents, order=3):
        self.order = order
        self.c = [defaultdict(Counter) for _ in range(max(order, 1))]
        self.ch = [defaultdict(Counter) for _ in range(5)]
        for s in sents:
            h = ["<s>"] * 2 + s
            for i in range(2, len(h)):
                for n in range(order):
                    self.c[n][tuple(h[i - n:i])][h[i]] += 1
        # letters: from the running words (order 0) or from the distinct words (as the back-off for unseen ones)
        for w, n in Counter(w for s in sents for w in s).items():
            n = n if order == 0 else 1
            t = "^^^^" + w + "$"
            for i in range(4, len(t)):
                for m in range(5):
                    self.ch[m][t[i - m:i]][t[i]] += n
        self.tot = [{h: (sum(c.values()), len(c)) for h, c in d.items()} for d in self.c]
        self.ctot = [{h: (sum(c.values()), len(c)) for h, c in d.items()} for d in self.ch]
        self.words = len(self.c[0].get((), ())) if order else 0
        self.cache = {}
        self.spelt, self.look = {}, {}
        self.best_start = {}  # word start -> ln P of the likeliest known word that begins so
        if order:
            for w in list(self.c[0][()]):
                lp = self.logp((), w)
                for i in range(len(w) + 1):
                    if lp > self.best_start.get(w[:i], NEG):
                        self.best_start[w[:i]] = lp

    def spell(self, w):
        if w not in self.spelt:
            t, lp = "^^^^" + w + "$", 0.0
            for i in range(4, len(t)):
                p = 1 / 40
                for m in range(5):
                    h = t[i - m:i]
                    if h in self.ctot[m]:
                        n, k = self.ctot[m][h]
                        p = (self.ch[m][h][t[i]] + k * p) / (n + k)
                lp += math.log(p)
            self.spelt[w] = lp
        return self.spelt[w]

    def ahead(self, part):
        """For a word still being written: the best ln P any word starting like this can reach (known or spelt)."""
        got = self.look.get(part)
        if got is None:
            t, lp = "^^^^" + part, 0.0
            for i in range(4, len(t)):
                p = 1 / 40
                for m in range(5):
                    h = t[i - m:i]
                    if h in self.ctot[m]:
                        n, k = self.ctot[m][h]
                        p = (self.ch[m][h][t[i]] + k * p) / (n + k)
                lp += math.log(p)
            if self.order:
                n, k = self.tot[0][()]
                lp += math.log(k / (n + k))  # an unseen word pays the back-off first
                lp = max(lp, self.best_start.get(part, NEG))
            got = self.look[part] = lp
        return got

    def logp(self, hist, w):
        if self.order == 0:
            return self.spell(w)
        hist = hist[-(self.order - 1):] if self.order > 1 else ()
        got = self.cache.get((hist, w))
        if got is None:
            p = max(math.exp(self.spell(w)), 1e-30)
            for n in range(self.order):
                h = hist[len(hist) - n:]
                if h in self.tot[n]:
                    c, k = self.tot[n][h]
                    p = (self.c[n][h][w] + k * p) / (c + k)
            got = self.cache[(hist, w)] = math.log(p)
        return got


# ---------- decoding ----------

class Node:
    __slots__ = ("parent", "tok", "word", "hist", "bonus", "kids", "score")

    def __init__(self, parent, tok, word, hist, bonus):
        self.parent, self.tok, self.word, self.hist, self.bonus, self.kids = parent, tok, word, hist, bonus, {}
        self.score = bonus  # bonus = finished words; score also holds the outlook of the word being written


class Decoder:
    def __init__(self, vocab, lm=None, a=0.0, b=0.0, boost=(), bonus=0.0, beam=16, cap=0.0):
        self.cap = -cap if cap else NEG
        self.vocab, self.lm, self.a, self.b, self.boost, self.bonus, self.beam = vocab, lm, a, b, boost, bonus, beam

    def word_bonus(self, hist, word):
        if not word:
            return 0.0, hist
        k = key(word)
        s = 0.0
        if self.lm is not None and k:
            s += self.a * (max(self.cap, self.lm.logp(hist, k)) + self.b)
        if k in self.boost:
            s += self.bonus
        return s, (hist + (k,))[-2:] if k else hist

    def child(self, n, tok):
        c = n.kids.get(tok)
        if c is None:
            t = self.vocab[tok]
            if t.startswith("▁"):
                s, h = self.word_bonus(n.hist, n.word)
                c = Node(n, tok, t[1:], h, n.bonus + s)
            else:
                c = Node(n, tok, n.word + t, n.hist, n.bonus)
            if self.lm is not None and c.word:
                # Without this, a word pays only once it ends, and the beam fills with run-together words that never do.
                # The last letter group may still change ("ka" becomes "ki", "kal"), so a final vowel is left open.
                k = key(c.word)
                if len(k) > 1 and k[-1] in "aeiou":
                    k = k[:-1]
                c.score = c.bonus + self.a * (max(self.cap, self.lm.ahead(k)) + self.b)
            n.kids[tok] = c
        return c

    def decode(self, ids, lps, blank_lp, blank):
        """CTC prefix beam search. Returns the best token ids."""
        root = Node(None, -1, "", ("<s>", "<s>"), 0.0)
        beam = [(root, 0.0, NEG)]  # node, log P ending in blank, log P ending in its last token
        for t in range(len(ids)):
            bl = blank_lp[t]
            if bl > -0.0005:  # certain blank: nothing can start here
                beam = [(n, lae(pb, pn) + bl, NEG) for n, pb, pn in beam]
                continue
            cand = [(i, p) for i, p in zip(ids[t], lps[t]) if p > -8.0 and i != blank]
            nxt = {}
            for n, pb, pn in beam:
                tot = lae(pb, pn)
                e = nxt.get(n)
                if e is None:
                    e = nxt[n] = [NEG, NEG]
                e[0] = lae(e[0], tot + bl)
                for i, p in cand:
                    if i == n.tok:
                        e[1] = lae(e[1], pn + p)
                        src = pb
                    else:
                        src = tot
                    if src > -1e29:
                        c = self.child(n, i)
                        f = nxt.get(c)
                        if f is None:
                            f = nxt[c] = [NEG, NEG]
                        f[1] = lae(f[1], src + p)
            items = [(lae(v[0], v[1]) + n.score, n, v) for n, v in nxt.items()]
            items.sort(key=lambda x: -x[0])
            floor = items[0][0] - 14.0
            beam = [(n, v[0], v[1]) for s, n, v in items[:self.beam] if s >= floor]
        best = max(beam, key=lambda x: lae(x[1], x[2]) + x[0].bonus + self.word_bonus(x[0].hist, x[0].word)[0])[0]
        out = []
        while best.parent is not None:
            out.append(best.tok)
            best = best.parent
        return out[::-1]


def lae(a, b):
    if a < b:
        a, b = b, a
    return a if b < a - 30 else a + math.log1p(math.exp(b - a))


def align(tokens, ids, lps, blank_lp):
    """Viterbi: the frame each token starts at and its best log-probability (what word times and scores come from)."""
    T, L = len(ids), len(tokens)
    lp = np.full((T, 2 * L + 1), -25.0)
    lp[:, 0::2] = blank_lp[:, None]
    for j, tok in enumerate(tokens):
        hit = ids == tok
        rows = hit.any(1)
        lp[rows, 2 * j + 1] = lps[hit]
    S = 2 * L + 1
    score, back = np.full(S, -1e18), np.zeros((T, S), np.int8)
    score[:2] = lp[0, :2]
    skip = np.zeros(S, bool)
    skip[3::2] = [tokens[j] != tokens[j - 1] for j in range(1, L)]
    for t in range(1, T):
        one = np.concatenate(([-1e18], score[:-1]))
        two = np.where(skip, np.concatenate(([-1e18, -1e18], score[:-2])), -1e18)
        m = np.stack([score, one, two])
        back[t] = m.argmax(0)
        score = m.max(0) + lp[t]
    s = S - 1 if L == 0 or score[S - 1] >= score[S - 2] else S - 2
    start, prob = [0] * L, [-25.0] * L
    for t in range(T - 1, -1, -1):
        if s % 2:
            start[s // 2] = t
            prob[s // 2] = max(prob[s // 2], lp[t, s])
        s -= int(back[t, s])
    return start, prob


def greedy(ids, lps, blank_lp, blank):
    best = np.where(lps[:, 0] >= blank_lp, ids[:, 0], blank) if len(ids) else []
    out, prev = [], blank
    for b in best:
        if b != blank and b != prev:
            out.append(int(b))
        prev = b
    return out


def parse(cfg):
    if cfg.startswith("greedy"):
        return {"beam": 0, "lm": "none"}
    d = {"beam": 16, "lm": "none", "order": 3, "a": 0.0, "b": 0.0, "names": 0.0, "allfix": 0, "cap": 0.0}
    for kv in cfg.split(","):
        k, v = kv.split("=")
        d[k] = v if k == "lm" else type(d[k])(float(v))
    return d


def run(job):
    work, db, car, name, cfg = job
    import replay
    c = parse(cfg)
    ev = Path(car) if name.startswith("car") else Path(work) / "talk"
    conv = "car" if name.startswith("car") else "talk"
    z = np.load(Path(work) / "cache" / f"{name}.npz")
    vocab = {}
    for line in (replay.IC / "tokens.txt").read_text(encoding="utf-8").splitlines():
        if line.strip():
            tok, i = line.rsplit(" ", 1)
            vocab[int(i)] = tok
    blank = max(vocab)
    sents, boost, mine, own, _ = corpus(db, conv, c["lm"])
    if c.get("allfix"):
        boost = boost | mine
    mk = lambda extra: Decoder(vocab, NGram(sents + extra, c["order"]) if c["lm"] != "none" else None, c["a"], c["b"],
                               boost if c["names"] else (), c["names"], c["beam"], c["cap"])
    span = float(z["pieces"][-1][1])
    if c["beam"] == 0:
        decs = None
    elif c["lm"] == "cheat":
        decs = [mk([keys(t) for t, _, _ in own])] * 5
    elif c["lm"] == "block":
        decs = [mk([keys(t) for t, s, e in own if e / 1000 <= span * k / 5 or s / 1000 >= span * (k + 1) / 5]) for k in range(5)]
    else:
        decs = [mk([])] * 5
    # Only pieces that hold scored words are decoded; LM_FULL=1 decodes all (for speed against the model's time).
    full = os.environ.get("LM_FULL") == "1"
    lines = json.loads((ev / "lines.json").read_text(encoding="utf-8"))
    scored = [(l["startMs"] / 1000, l["endMs"] / 1000) for l in lines if l["correctedBy"] == "you" or l["checked"]]
    if conv == "car":
        scored.append((0.0, 420.0))  # the checked stretch, pauses included
    pieces, at, spent, result = z["pieces"], 0, 0.0, []
    ids_all, lps_all, bl_all = z["ids"], z["lps"], z["blank"]  # read once: an npz unpacks on every access
    for n, ((s, e), size) in enumerate(zip(pieces, z["sizes"])):
        ids, lps, bl = ids_all[at:at + size], lps_all[at:at + size], bl_all[at:at + size]
        at += size
        if not full and not any(a < e + 0.3 and b > s - 0.3 for a, b in scored):
            continue  # nothing in this piece is scored
        il, pl, blist = ids.tolist(), lps.tolist(), bl.tolist()
        t = time.process_time()
        if decs is None:
            toks = greedy(ids, lps, bl, blank)
        else:
            toks = decs[min(4, int(5 * s / span))].decode(il, pl, blist, blank)
        spent += time.process_time() - t
        words = []
        if toks:
            starts, probs = align(toks, ids, lps, bl)
            for tok, f, p in zip(toks, starts, probs):
                txt = vocab[tok]
                if txt.startswith("▁") or not words:
                    words.append({"t": round(float(s) + f * FRAME_S, 3), "w": "", "min_prob": 1.0})
                words[-1]["w"] += txt.replace("▁", "")
                words[-1]["min_prob"] = round(min(words[-1]["min_prob"], math.exp(p)), 4)
        words = [w for w in words if w["w"]]
        result.append({"id": n, "start": float(s), "end": float(e), "text": " ".join(w["w"] for w in words), "words": words})
    out = Path(work) / "runs" / name / cfg.replace("=", "").replace(",", "_").replace("+", "P")
    out.mkdir(parents=True, exist_ok=True)
    (out / "pieces.json").write_text(json.dumps({"pieces": result}, ensure_ascii=False), encoding="utf-8")
    replay.write_words(ev, out, result)
    return name, cfg, out.name, spent


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    from score import gradle_align, right_vector
    work, db, car = Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3])
    cfgs = list(dict.fromkeys(["greedy"] + sys.argv[4:]))
    names = os.environ.get("LM_SETS", "car,talk").split(",")
    jobs = [(str(work), db, str(car), n, c) for c in cfgs for n in names]
    with Pool(int(os.environ.get("LM_PROCS", "7"))) as p:
        done = p.map(run, jobs, chunksize=1)
    spent = {(n, c): t for n, c, _, t in done}
    folder = {c: f for _, c, f, _ in done}
    rows = {c: {} for c in cfgs}
    tag = str(os.getpid())
    for n in names:
        ev = car if n.startswith("car") else work / "talk"
        sets = {"yours": ("reference-yours.md", "all", "words-yours.tsv")}
        if n.startswith("car"):
            sets["checked"] = ("reference.md", "-".join(json.loads((ev / "meta.json").read_text())["range"]), "words.tsv")
        for s, (ref, rng, wf) in sets.items():
            adir = work / "align" / f"{n}-{s}-{tag}"
            res = gradle_align(ev / ref, rng, adir, [(folder[c], work / "runs" / n / folder[c] / wf) for c in cfgs])
            base = right_vector(adir / "greedy.align.tsv")
            for c in cfgs:
                r, mine = res[folder[c]], right_vector(adir / f"{folder[c]}.align.tsv")
                r["fixed"] = sum(1 for i, ok in mine.items() if ok and not base.get(i))
                r["broke"] = sum(1 for i, ok in base.items() if ok and not mine.get(i))
                rows[c][f"{n}-{s}"] = r
    for c in cfgs:
        rec = {"config": c, "sets": rows[c], "seconds": {n: round(spent[(n, c)], 1) for n in names}}
        with open(work / "results.jsonl", "a", encoding="utf-8") as f:
            f.write(json.dumps(rec) + "\n")
        parts = []
        for s, r in rows[c].items():
            parts.append(f"{s} {r['wer']:.1f} ({r['wer'] - rows['greedy'][s]['wer']:+.1f}) S{r['near'] + r['changed']} I{r['extra']} "
                         f"D{r['missed']} {r['fixed']}/{r['broke']}")
        print(f"{c:44s} " + " | ".join(parts) + f" | {sum(spent[(n, c)] for n in names):.0f} s")


if __name__ == "__main__":
    main()
