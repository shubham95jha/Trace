#!/usr/bin/env python3
"""Checks the docs every new chat starts from: small enough, and still true.

    python scripts/check-docs.py

Covers CLAUDE.md, docs/STATUS.md, docs/PHONE.md, docs/COORDINATOR.md and docs/map/*.md:
- size limits, so they stay cheap to read;
- every file or folder they name exists;
- every class, function or constant a map names is still in the code;
- every decision number a map names exists;
- every map is listed in CLAUDE.md, and every folder of app code is in some map.

Standard library only, takes a few seconds. Exit code 1 if something is wrong.
"""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KB = 1024
LIMITS = {"CLAUDE.md": 8 * KB, "docs/STATUS.md": 5 * KB, "docs/PHONE.md": 6 * KB, "docs/COORDINATOR.md": 6 * KB}
MAP_LIMIT = 5 * KB

# Not in git on purpose (private, big or built), so a missing one is not a mistake.
NOT_IN_GIT = ("local-audio", "local-models", "speech-test", "test-audio", "local.properties", "MY-TASKS.md", "NIGHT-PLAN.md",
              "speech/src/main/jniLibs", "app/build/")
# Folders inside the app's private storage on the phone.
ON_THE_PHONE = ("files/", "no_backup/", "cache/", "databases/")
# A dated folder like "capture-fixes-2026-12-23/": results in the main checkout's local-audio/ (private, not in git).
RESULTS = re.compile(r"^[\w-]+-\d{4}-\d\d(?:-\d\d)?/")
# Names that belong to Android, Gradle or a library, and placeholders ("N.json" = any version's schema file).
NOT_OURS = {"connectedAndroidTest", "MIGRATION_x_y", "MIGRATION_x_y_SQL", "app/schemas/…/N.json"}

PATH_START = re.compile(r"^(?:docs|scripts|tools|app|ai|speech|ai-bench|recognizer-probe)/|^[\w-]+\.md$")
CODE_NAME = re.compile(r"^[A-Za-z_][\w.]*(?:\(\))?$")
NUMBERS = r"\d{1,3}(?:[–-]\d{1,3})?"

problems, hints = [], []


def tracked_files():
    """What git knows plus new files not added yet, as paths with forward slashes."""
    out = subprocess.run(["git", "ls-files", "--cached", "--others", "--exclude-standard"],
                         cwd=ROOT, capture_output=True, encoding="utf-8", check=True).stdout
    return [f for f in out.splitlines() if (ROOT / f).is_file()]


def results_folder():
    """`local-audio/` of the main checkout, also when this runs in a worktree."""
    git = subprocess.run(["git", "rev-parse", "--path-format=absolute", "--git-common-dir"],
                         cwd=ROOT, capture_output=True, encoding="utf-8", check=True).stdout
    return Path(git.strip()).parent / "local-audio"


def as_regex(path):
    """`app/…/data/*Test` -> a regex on repo paths: "…" is any folders, "*" any part of a name."""
    parts = [re.escape(p) for p in path.rstrip("/").split("…")]
    return ".*".join(parts).replace(r"\*", "[^/]*")


def path_exists(path, files):
    if path.startswith(NOT_IN_GIT + ON_THE_PHONE) or path in NOT_OURS:
        return True
    if RESULTS.match(path):
        folder = results_folder()
        return not folder.is_dir() or (folder / path).exists()
    rx = re.compile(r"(?:^|/)" + as_regex(path) + r"(?:\.kt)?(?:/|$)")
    return any(rx.search(f) for f in files)


def check_text(name, text, files, words, stems, decisions):
    is_map = name.startswith("docs/map/")
    prose = re.sub(r"(?ms)^\s*```.*?^\s*```", "", text)
    for span in re.findall(r"`([^`\n]+)`", prose) + re.findall(r"\]\(([^)#\s]+)\)", prose):
        for token in span.split():
            token = token.strip("\"',;:()").removeprefix("../")
            if PATH_START.match(token) and "<" not in token and "$" not in token:
                if not path_exists(token, files):
                    problems.append(f"{name}: no such file or folder: {token}")
        if not is_map or " " in span or "<" in span:
            continue
        if "/" in span and not PATH_START.match(span):  # `lock/LockGate.kt`, `data/*Test`, `watcher/`
            if re.match(r"^[\w*.…/-]+$", span) and not span.startswith((".", "/")) and not path_exists(span, files):
                problems.append(f"{name}: no such file or folder: {span}")
        elif CODE_NAME.match(span) and span not in NOT_OURS:
            for part in span.removesuffix("()").split("."):
                looks_like_code = re.search(r"[a-z][A-Z]|_|^[A-Z]", part) and len(part) > 2
                if looks_like_code and part not in words and part not in stems:
                    problems.append(f"{name}: not in the code any more: {span}")
                    break
    if not is_map:
        return
    in_brackets = re.findall(rf"\(({NUMBERS}(?:, ?{NUMBERS})*)\)", prose)
    named = re.findall(rf"[Dd]ecisions? ({NUMBERS}(?:, ?{NUMBERS})*)", prose)
    section = prose.partition("## Decisions")[2]
    listed = re.findall(NUMBERS, re.sub(r"`[^`]*`|v\d+|version \d+", "", section))
    for group in in_brackets + named + listed:
        for one in re.findall(NUMBERS, group):
            first, _, last = one.replace("–", "-").partition("-")
            if not any(n in decisions for n in range(int(first), int(last or first) + 1)):
                problems.append(f"{name}: no such decision: {one}")


def main():
    files = tracked_files()
    code = [f for f in files if f.endswith((".kt", ".kts", ".java", ".xml", ".py", ".sh", ".ps1", ".pro"))]
    words, stems = set(), {Path(f).stem for f in files}
    for f in code:
        words.update(re.findall(r"[A-Za-z_]\w+", (ROOT / f).read_text(encoding="utf-8", errors="ignore")))
    decisions = {int(n) for n in re.findall(r"(?m)^## (\d+)\. ", (ROOT / "docs/DECISIONS.md").read_text(encoding="utf-8"))}

    maps = sorted(p.relative_to(ROOT).as_posix() for p in (ROOT / "docs/map").glob("*.md"))
    start = (ROOT / "CLAUDE.md").read_text(encoding="utf-8")
    all_maps = ""
    for name in [*LIMITS, *maps]:
        text = (ROOT / name).read_text(encoding="utf-8")
        size, limit = len(text.encode("utf-8")), LIMITS.get(name, MAP_LIMIT)
        print(f"{size:6} of {limit} bytes  {name}")
        if size > limit:
            problems.append(f"{name}: {size} bytes, limit {limit}. Cut what's finished or belongs in docs/DECISIONS.md.")
        check_text(name, text, files, words, stems, decisions)
        if name in maps:
            all_maps += text
            if name not in start:
                problems.append(f"{name}: not in CLAUDE.md's table, so nobody will find it")

    for module, base in (("app", "app/src/main/kotlin/app/trace/android/"), ("ai", "ai/src/main/kotlin/app/trace/ai/")):
        folders = {f[len(base):].split("/")[0] for f in files if f.startswith(base) and "/" in f[len(base):]}
        for folder in sorted(folders):
            if f"{folder}/" not in all_maps:
                hints.append(f"no map mentions {base}{folder}/")

    for h in hints:
        print("hint:", h)
    for p in dict.fromkeys(problems):
        print("PROBLEM:", p)
    print(f"{len(set(problems))} problems, {len(hints)} hints")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())
