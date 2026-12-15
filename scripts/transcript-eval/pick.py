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


def piece_errors(eval_dir, run, set_name, pieces):
    """Errors per piece from score.py's alignment (dropped words go to the piece of the word before them)."""
    owner = {}
    k = 0
    for p in pieces:
        for _ in p["words"]:
            owner[k] = p["id"]
            k += 1
    errs = {}
    for line in (eval_dir / "align" / set_name / f"{run}.align.tsv").read_text(encoding="utf-8").splitlines():
        f = line.split("\t")
        if f[3] in ("SAME", "UNCLEAR"):
            continue
        wid = int(f[1])
        if wid < 0:
            continue
        pid = owner.get(wid)
        errs[pid] = errs.get(pid, 0) + 1
    return errs


def main():
    eval_dir = Path(sys.argv[1])
    load = lambda r: json.loads((eval_dir / "runs" / r / "pieces.json").read_text(encoding="utf-8"))["pieces"]
    ic, wh = load("ctc"), load("whisper")
    assert [(p["start"], p["end"]) for p in ic] == [(p["start"], p["end"]) for p in wh], "different cuts"
    rules = {f"pick-conf-{th}": (lambda th: lambda i: piece_conf(ic[i]) < th)(th) for th in (0.5, 0.6, 0.7, 0.8)}
    rules["pick-whisper-all"] = lambda i: True
    for set_name in ("checked", "yours"):
        e_ic, e_wh = piece_errors(eval_dir, "ctc", set_name, ic), piece_errors(eval_dir, "whisper", set_name, wh)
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
