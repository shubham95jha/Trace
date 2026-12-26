"""A page to listen and choose: the same clip, two models' texts, without saying which is whose (decision 978).

    python -I scripts/public-hindi/blind.py make  <private eval folder> <run today> <run new> <page.html> <key.json>
    python -I scripts/public-hindi/blind.py count <key.json> "1A 2B 3= 4? ..."

Private: the page holds the user's voice and words, so it and the key go under local-audio/. This prints numbers only.
"""
import base64
import difflib
import html
import io
import json
import math
import random
import re
import sys
import wave
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evaluate import words  # noqa: E402

SHORT, LONG, GAP, COUNT, SEED, PAD = 2.0, 10.0, 0.4, 20, 978, 0.25


def windows(a, b):
    """One piece, cut where neither text has a word: [(start, end, words a, words b)], each at most LONG seconds."""
    x, y = ([(w["t"], w["w"]) for w in p["words"]] for p in (a, b))
    times = sorted(t for t, _ in x + y)
    edges = [a["start"]] + [q - 0.1 for p, q in zip(times, times[1:]) if q - p >= GAP] + [a["end"]]
    out, i = [], 0
    while i < len(edges) - 1:
        j = i + 1
        while j + 1 < len(edges) and edges[j + 1] - edges[i] <= LONG:
            j += 1
        s, e = edges[i], edges[j]
        last = j == len(edges) - 1
        inside = lambda ws: [w for t, w in ws if (s <= t or i == 0) and (t < e or last)]
        out.append((s, e, inside(x), inside(y)))
        i = j
    return out


def marked(mine, other):
    """The text as HTML, with the words the other one hasn't in bold. Also how many differ."""
    keys = lambda ws: [" ".join(k for _, k in words(w)) for w in ws]
    out, n = [], 0
    for op, i, j, p, q in difflib.SequenceMatcher(None, keys(mine), keys(other), autojunk=False).get_opcodes():
        text = html.escape(" ".join(mine[i:j]))
        if op == "equal":
            out.append(text)
        else:
            n += max(j - i, q - p)
            out += [f"<b>{text}</b>"] if text else []
    return " ".join(out) or "<i>(nothing written)</i>", n


def clip(file, s, e):
    with wave.open(str(file)) as w:
        sr, n = w.getframerate(), w.getnframes()
        assert w.getnchannels() == 1 and w.getsampwidth() == 2
        p, q = max(0, int((s - PAD) * sr)), min(n, int((e + PAD) * sr))
        w.setpos(p)
        x = np.frombuffer(w.readframes(q - p), np.int16).astype(np.float32)
    x = x * min(20.0, 26000 / max(1.0, np.abs(x).max()))  # quiet clips louder: only for the ear
    f = io.BytesIO()
    with wave.open(f, "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(sr)
        w.writeframes(x.astype(np.int16).tobytes())
    return base64.b64encode(f.getvalue()).decode()


PAGE = """<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Which text is closer?</title>
<style>:root{color-scheme:light dark}body{font:17px/1.6 system-ui,sans-serif;max-width:760px;margin:0 auto;padding:24px 16px 150px}
.c{border-top:1px solid #8886;padding:20px 0}audio{width:100%}.t{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin:10px 0}
.t div{border:1px solid #8886;border-radius:8px;padding:10px;font-size:19px;overflow-wrap:anywhere}.t small{display:block;font-size:14px;opacity:.75}
b{background:#f5c54255;border-radius:3px;font-weight:600}button{font:inherit;padding:8px 14px;margin:0 6px 6px 0;border:1px solid #888;border-radius:8px;background:none;color:inherit;cursor:pointer}
button[aria-pressed=true]{background:#1a5fb4;color:#fff;border-color:#1a5fb4}#bar{position:fixed;left:0;right:0;bottom:0;background:Canvas;border-top:1px solid #8886;padding:12px 16px}
#bar>div{max-width:728px;margin:auto}#out{width:100%;font:15px monospace;box-sizing:border-box}@media(max-width:560px){.t{grid-template-columns:1fr}}</style></head><body>
<h1>Which text is closer to what was said?</h1>
<p>Listen to each clip, as often as you like, and pick the better text. The marked words are where the two differ. A skipped word is as wrong as an invented one.
Spelling doesn't matter. The two models are shuffled, so A isn't always the same one. Your choices are kept if you close the page.</p>
@CARDS<div id="bar"><div><span id="n"></span> <button id="copy">Copy my answers</button><input id="out" readonly aria-label="Your answers"></div></div>
<script>const N=@COUNT,K="blind-978";let a={};try{a=JSON.parse(localStorage.getItem(K))||{}}catch(e){}
function show(){document.querySelectorAll("button[data-i]").forEach(b=>b.setAttribute("aria-pressed",a[b.dataset.i]===b.dataset.v));
const d=Object.keys(a).length;document.getElementById("n").textContent=d+" of "+N+" done";
document.getElementById("out").value=Array.from({length:N},(_,i)=>a[i+1]?(i+1)+a[i+1]:"").filter(Boolean).join(" ")}
document.addEventListener("click",e=>{const b=e.target.closest("button");if(!b)return;if(b.dataset.i){a[b.dataset.i]=b.dataset.v;try{localStorage.setItem(K,JSON.stringify(a))}catch(x){}show()}
else{const o=document.getElementById("out");o.select();document.execCommand("copy");b.textContent="Copied. Paste it in the chat"}});
document.addEventListener("play",e=>document.querySelectorAll("audio").forEach(x=>x!==e.target&&x.pause()),true);show()</script></body></html>"""


def make(folder, today, new, page, key):
    folder = Path(folder)
    one, two = (json.loads((folder / "runs" / r / "pieces.json").read_text(encoding="utf-8"))["pieces"] for r in (today, new))
    rng, found = random.Random(SEED), []
    for a, b in zip(one, two):
        assert (a["start"], a["end"]) == (b["start"], b["end"])
        fit = [w for w in windows(a, b) if SHORT <= w[1] - w[0] <= LONG and marked(w[2], w[3])[1] >= 2]
        if fit:
            found.append(rng.choice(fit))
    picked = rng.sample(found, COUNT)
    cards, order = [], []
    for i, (s, e, x, y) in enumerate(picked, 1):
        flip = rng.random() < 0.5
        order.append("new" if flip else "today")  # whose text is A
        p, q = marked(x, y)[0], marked(y, x)[0]
        p, q = (q, p) if flip else (p, q)
        buttons = "".join(f'<button data-i="{i}" data-v="{v}" aria-pressed="false">{t}</button>' for v, t in (("A", "A is better"), ("B", "B is better"), ("=", "About the same"), ("?", "Can't tell")))
        cards.append(f'<div class="c"><h2>{i}</h2><audio controls preload="metadata" src="data:audio/wav;base64,{clip(folder / "audio.wav", s, e)}"></audio>'
                     f'<div class="t"><div><small>A</small>{p}</div><div><small>B</small>{q}</div></div>{buttons}</div>')
    Path(page).parent.mkdir(parents=True, exist_ok=True)
    Path(page).write_text(PAGE.replace("@COUNT", str(COUNT)).replace("@CARDS", "\n".join(cards)), encoding="utf-8")
    Path(key).write_text(json.dumps(order), encoding="utf-8")
    long = [w[1] - w[0] for w in picked]
    print(f"{len(found)} pieces with a clip that fits, {COUNT} picked, {min(long):.1f} to {max(long):.1f} s, {sum(long):.0f} s together; empty texts: {sum(not w[2] or not w[3] for w in picked)}")


def count(key, answers):
    order, got = json.loads(Path(key).read_text(encoding="utf-8")), dict(re.findall(r"(\d+)\s*([ABab=?])", answers))
    won = {"new": 0, "today": 0}
    for i, a in enumerate(order, 1):
        v = got.get(str(i), "?").upper()
        if v in "AB":
            won[a if v == "A" else ({"new", "today"} - {a}).pop()] += 1
    n = sum(won.values())
    p = sum(math.comb(n, k) for k in range(won["new"], n + 1)) / 2 ** n
    print(f"{len(got)} answered, {n} decided: trained {won['new']}, today {won['today']}; by chance {100 * p:.1f} %: {'the trained model wins' if n >= 12 and p < 0.05 else 'it stays out'}")


if __name__ == "__main__":
    {"make": make, "count": count}[sys.argv[1]](*sys.argv[2:])
