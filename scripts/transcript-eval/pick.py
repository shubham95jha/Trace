#!/usr/bin/env python3
"""(d) Hinglish Swift for the pieces IndicConformer is unsure of (decision 504).

  python scripts/transcript-eval/pick.py <eval dir>

Needs runs "ctc" (IndicConformer with word scores) and "whisper" (Hinglish Swift on the same pieces), both scored by
score.py. Whisper in sherpa-onnx gives no scores, so the choice can only use IndicConformer's: a piece whose words
are unsure (mean of the words' lowest token probability under a threshold) is replaced by Whisper's text.
Also writes an "oracle" that takes, per piece, whichever engine made fewer errors against your corrections: no rule
can beat it, so if even the oracle gains little, the idea is dead.

Writes runs/pick-<rule>/ (words.tsv, words-yours.tsv, pieces.json); then run score.py on them.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from replay import write_words  # noqa: E402


def piece_conf(p):
    ws = p["words"]
    return sum(w["min_prob"] for w in ws) / len(ws) if ws else 1.0


def word_owner(pieces):
    owner, k = {}, 0
    for p in pieces:
        for _ in p["words"]:
            owner[k] = p["id"]
            k += 1
    return owner


def read_align(eval_dir, run, set_name):
    rows = []
    for line in (eval_dir / "align" / set_name / f"{run}.align.tsv").read_text(encoding="utf-8").splitlines():
        f = line.split("\t")
        rows.append((f[0], int(f[1]), f[3], int(f[5])))  # kind, word id, verdict, index of your word (-1 = extra)
    return rows


def ref_owner(rows, owner):
    """Which piece each of your words belongs to, from one engine's alignment: the piece of the word aligned to it,
    or for a dropped word the piece of the word before it. Both engines are then judged over the same words."""
    out = {}
    for kind, wid, verdict, ri in rows:
        if ri >= 0 and wid >= 0 and ri not in out:
            out[ri] = owner.get(wid)
    return out


def piece_errors(rows, owner, ref_piece):
    """Errors per piece: your words in that piece the engine got wrong (changed, near-miss or dropped), plus the
    engine's extra words in it. Words judged UNCLEAR don't count."""
    errs = {}
    for kind, wid, verdict, ri in rows:
        if verdict in ("SAME", "UNCLEAR"):
            continue
        pid = owner.get(wid) if ri < 0 else ref_piece.get(ri)
        if pid is not None:
            errs[pid] = errs.get(pid, 0) + 1
    return errs


def main():
    eval_dir = Path(sys.argv[1])
    load = lambda r: json.loads((eval_dir / "runs" / r / "pieces.json").read_text(encoding="utf-8"))["pieces"]
    ic, wh = load("ctc"), load("whisper")
    assert [(p["start"], p["end"]) for p in ic] == [(p["start"], p["end"]) for p in wh], "different cuts"
    rules = {f"pick-conf-{th}": (lambda th: lambda i: piece_conf(ic[i]) < th)(th) for th in (0.5, 0.6, 0.7, 0.8)}
    rules["pick-whisper-all"] = lambda i: True
    o_ic, o_wh = word_owner(ic), word_owner(wh)
    for set_name in ("checked", "yours"):
        r_ic, r_wh = read_align(eval_dir, "ctc", set_name), read_align(eval_dir, "whisper", set_name)
        ref_piece = ref_owner(r_ic, o_ic)
        e_ic, e_wh = piece_errors(r_ic, o_ic, ref_piece), piece_errors(r_wh, o_wh, ref_piece)
        rules[f"pick-oracle-{set_name}"] = (lambda a, b: lambda i: b.get(i, 0) < a.get(i, 0))(e_ic, e_wh)
    for name, use_whisper in rules.items():
        out = eval_dir / "runs" / name
        out.mkdir(parents=True, exist_ok=True)
        pieces = [json.loads(json.dumps(wh[i] if use_whisper(i) else ic[i], ensure_ascii=False)) for i in range(len(ic))]
        (out / "pieces.json").write_text(json.dumps({"variant": name, "pieces": pieces}, ensure_ascii=False), encoding="utf-8")
        write_words(eval_dir, out, pieces)
        print(f"{name}: Whisper on {sum(1 for i in range(len(ic)) if use_whisper(i))} of {len(ic)} pieces")


if __name__ == "__main__":
    main()
