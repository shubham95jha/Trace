#!/usr/bin/env python3
"""Scores replays against your corrections, with the app's own word comparison (decisions 500-509).

  python scripts/transcript-eval/score.py <eval dir> [variant ...]      (default: every run in <eval dir>/runs)

Two sets per eval (see build.py):
  checked   reference.md, the stretch you went through line by line; every word the model wrote whose piece starts
            in it counts, so extra words in the pauses count too.
  yours     reference-yours.md, every line you corrected anywhere; only words whose time falls in those lines count.
Both go through tools/transcript-score's `align` mode (WordAlign + LooseRoman, exactly the phone's Correct feature).

Writes <eval dir>/results.md and results.json, and <eval dir>/align/<set>/<variant>.align.tsv (private).
"Fixed"/"broke" count your words that a variant got right where base got them wrong, and the reverse.
The null-N runs (base on audio with +-1 LSB of noise) show how much WER moves by chance; a real change has to move
it by more than they do.
"""
import json
import os
import re
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
LINE = re.compile(r"^(\S+)\s+ref (\d+)\s+same (\d+)\s+near (\d+)\s+changed (\d+)\s+missed (\d+)\s+extra (\d+)\s+WER ([\d.]+) %")


def gradle_align(reference: Path, rng: str, out_dir: Path, engines):
    gradlew = REPO / ("gradlew.bat" if os.name == "nt" else "gradlew")
    args = " ".join(["align", reference.as_posix(), rng, out_dir.as_posix()] + [f"{n}={p.as_posix()}" for n, p in engines])
    r = subprocess.run([str(gradlew), "--offline", "-q", "-p", "tools/transcript-score", "run", f"--args={args}"],
                       cwd=REPO, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode != 0:
        sys.exit(f"transcript-score failed:\n{r.stdout[-2000:]}\n{r.stderr[-3000:]}")
    res = {}
    for line in r.stdout.splitlines():
        m = LINE.match(line.strip())
        if m:
            name = m.group(1)
            ref, same, near, changed, missed, extra = map(int, m.groups()[1:7])
            res[name] = dict(ref=ref, same=same, near=near, changed=changed, missed=missed, extra=extra,
                             errors=near + changed + missed + extra, wer=float(m.group(8)))
    return res


def right_vector(tsv: Path):
    """For each of your words (by index): did the model write it (SAME)? From an align TSV."""
    right = {}
    for line in tsv.read_text(encoding="utf-8").splitlines():
        p = line.split("\t")
        if len(p) < 6 or p[5] in ("", "-1"):
            continue
        right[int(p[5])] = right.get(int(p[5]), False) or p[3] == "SAME"
    return right


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    eval_dir = Path(sys.argv[1])
    runs = eval_dir / "runs"
    names = sys.argv[2:] or sorted(p.name for p in runs.iterdir() if (p / "words.tsv").exists())
    meta = json.loads((eval_dir / "meta.json").read_text())
    rng = "-".join(meta["range"])
    sets = {
        "checked": (eval_dir / "reference.md", rng, "words.tsv"),
        "yours": (eval_dir / "reference-yours.md", "all", "words-yours.tsv"),
    }
    results = {}
    for set_name, (ref, r, words) in sets.items():
        out = eval_dir / "align" / set_name
        res = gradle_align(ref, r, out, [(n, runs / n / words) for n in names])
        base = right_vector(out / "base.align.tsv") if "base" in res else None
        for n, v in res.items():
            if base is not None and n != "base":
                mine = right_vector(out / f"{n}.align.tsv")
                v["fixed"] = sum(1 for i, ok in mine.items() if ok and not base.get(i, False))
                v["broke"] = sum(1 for i, ok in base.items() if ok and not mine.get(i, False))
            results.setdefault(n, {})[set_name] = v
    (eval_dir / "results.json").write_text(json.dumps(results, indent=1))
    nulls = [results[n]["checked"]["wer"] for n in results if n.startswith("null-")]
    lines = [f"# {eval_dir.name}: WER against your corrections", "",
             f"checked = {meta['range'][0]}-{meta['range'][1]} ({results[names[0]]['checked']['ref']} words); "
             f"yours = the {meta['linesCorrectedByYou']} lines you corrected ({results[names[0]]['yours']['ref']} words).", "",
             "| variant | checked WER | Δ base | missed | extra | fixed/broke | yours WER | Δ base | missed | extra |",
             "|---|---|---|---|---|---|---|---|---|---|"]
    b = results.get("base")
    for n in names:
        c, y = results[n]["checked"], results[n]["yours"]
        dc = f"{c['wer'] - b['checked']['wer']:+.1f}" if b else ""
        dy = f"{y['wer'] - b['yours']['wer']:+.1f}" if b else ""
        fb = f"{c.get('fixed', '')}/{c.get('broke', '')}" if "fixed" in c else ""
        lines.append(f"| {n} | {c['wer']:.1f} | {dc} | {c['missed']} | {c['extra']} | {fb} | {y['wer']:.1f} | {dy} | {y['missed']} | {y['extra']} |")
    if nulls:
        lines += ["", f"Noise floor (null runs, checked): WER {min(nulls):.1f}-{max(nulls):.1f} "
                      f"(base {b['checked']['wer']:.1f})." if b else ""]
    (eval_dir / "results.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
