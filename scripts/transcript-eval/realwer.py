"""Real WER on the checked stretch: WER with "same word, other script or format" counted as right (decision 245).

    python -I scripts/transcript-eval/realwer.py <eval dir> <run> [<run> ...]

The model may write an English word in Devanagari where you wrote it in Roman letters (संडे / sunday), or a number
as a word where you wrote digits. Those aren't errors. A same-word list ("engineWord<TAB>yourWord", judged by hand)
turns them into your word before aligning; tools/transcript-score's breakdown mode does the counting, with the same
alignment as the score.

Lists used, all PRIVATE (they hold your words), from local-audio/:
  - breakdown-2026-12-08/same.tsv (judged on the phone's transcript, decision 245);
  - <eval dir>/same-extra.tsv, if present (pairs judged later, e.g. for another engine). Every engine is scored with
    the union, so the lists favour none of them.

For each run it prints raw WER (no list) and real WER, and writes <eval dir>/realwer/<run>.tsv (every error left).
With <eval dir>/english-words.txt (the English words of the checked stretch as you spelled them, picked by hand), it
also prints how many of those the run got right (after the same-word list): the Hinglish measure.
"""
import json
import os
import re
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
LOCAL_AUDIO = next(p / "local-audio" for p in HERE.parents if (p / "local-audio").is_dir())
SAME_BASE = LOCAL_AUDIO / "breakdown-2026-12-08" / "same.tsv"


def clock(s: int) -> str:
    return f"{s // 60:02d}:{s % 60:02d}"


def engine_md(words_tsv: Path, lo: int, hi: int) -> str:
    """One turn per piece (words.tsv rows share their piece's start), only pieces starting inside [lo, hi)."""
    turns = {}
    for line in words_tsv.read_text(encoding="utf-8").splitlines():
        p = line.split("\t")
        if len(p) < 3:
            continue
        start = float(p[1])
        if lo <= int(start) < hi:
            turns.setdefault(start, []).append(p[2])
    return "\n".join(f"[{clock(int(s))}] Speaker 1: {' '.join(ws)}" for s, ws in sorted(turns.items())) + "\n"


def breakdown(reference: Path, engine: Path, out: Path, labels: Path, same: Path):
    gradlew = REPO / ("gradlew.bat" if os.name == "nt" else "gradlew")
    args = " ".join(["breakdown", reference.as_posix(), engine.as_posix(), out.as_posix(), labels.as_posix(), same.as_posix()])
    r = subprocess.run([str(gradlew), "--offline", "-q", "-p", "tools/transcript-score", "run", f"--args={args}"],
                       cwd=REPO, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode != 0:
        sys.exit(f"transcript-score failed:\n{r.stdout[-2000:]}\n{r.stderr[-3000:]}")
    raw = re.search(r"Without the same-word list: (\d+) errors", r.stdout)
    real = re.search(r"(\d+) errors over (\d+) of your words", r.stdout)
    words = int(real.group(2))
    return int(raw.group(1)) if raw else int(real.group(1)), int(real.group(1)), words


def english_right(eval_dir: Path, errors_tsv: Path):
    """(right, total) over your English words in the checked stretch; None without english-words.txt."""
    f = eval_dir / "english-words.txt"
    if not f.exists():
        return None
    eng = {w.lower() for l in f.read_text(encoding="utf-8").splitlines() if not l.startswith("#") for w in l.split()}
    total = 0
    for line in (eval_dir / "reference.md").read_text(encoding="utf-8").splitlines():
        m = re.match(r"^\[[\d:]+\]\s*[^:]*:\s*(.*)$", line)
        if m:
            total += sum(1 for w in re.findall(r"[A-Za-z]+", m.group(1)) if w.lower() in eng)
    wrong = 0
    for row in errors_tsv.read_text(encoding="utf-8").splitlines()[1:]:
        p = row.split("\t")
        if len(p) > 5 and p[3] != "LEFT_OUT" and p[5].lower() in eng:
            wrong += 1
    return total - wrong, total


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    eval_dir = Path(sys.argv[1])
    meta = json.loads((eval_dir / "meta.json").read_text())
    lo, hi = (int(x.split(":")[0]) * 60 + int(x.split(":")[1]) for x in meta["range"])
    work = eval_dir / "realwer"
    work.mkdir(exist_ok=True)
    same = work / "_same.tsv"
    parts = [SAME_BASE.read_text(encoding="utf-8")]
    if (eval_dir / "same-extra.tsv").exists():
        parts.append((eval_dir / "same-extra.tsv").read_text(encoding="utf-8"))
    same.write_text("\n".join(parts) + "\n", encoding="utf-8")
    labels = work / "_labels.tsv"
    labels.write_text("# none\n", encoding="utf-8")
    print(f"{eval_dir.name}, {meta['range'][0]}-{meta['range'][1]}; same-word pairs: "
          f"{sum(1 for l in same.read_text(encoding='utf-8').splitlines() if l.strip() and not l.startswith('#'))}")
    print("| run | WER | real WER | English words right |\n|---|---|---|---|")
    for run in sys.argv[2:]:
        md = work / f"{run}.engine.md"
        md.write_text(engine_md(eval_dir / "runs" / run / "words.tsv", lo, hi), encoding="utf-8")
        raw, real, words = breakdown(eval_dir / "reference.md", md, work / f"{run}.tsv", labels, same)
        eng = english_right(eval_dir, work / f"{run}.tsv")
        e = f"{eng[0]}/{eng[1]} ({100 * eng[0] / eng[1]:.0f} %)" if eng else ""
        print(f"| {run} | {100 * raw / words:.1f} | {100 * real / words:.1f} | {e} |", flush=True)


if __name__ == "__main__":
    main()
