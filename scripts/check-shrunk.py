#!/usr/bin/env python3
"""Did R8 remove something Android or a library starts by name? (decision 808)

    python scripts/check-shrunk.py            checks every shrunk build there is: release, trial, daily

Every class named in the finished manifest is created by its name, with an empty constructor. R8 can't see that and may
remove the constructor; nothing fails until the feature is used on the phone. R8 lists what it removed in usage.txt.
Exits with 1 if a constructor is gone. Standard library only.
"""
import re
import sys
from pathlib import Path

APP = Path(__file__).resolve().parent.parent / "app/build"
checked = bad = 0
for build in ("release", "trial", "daily"):
    usage = APP / f"outputs/mapping/{build}/usage.txt"
    manifest = next((APP / f"intermediates/merged_manifests/{build}").rglob("AndroidManifest.xml"), None)
    if not usage.exists() or manifest is None:
        print(f"{build}: not built")
        continue
    named = set(re.findall(r"[a-z]\w*(?:\.\w+)+\.[A-Z]\w*", manifest.read_text(encoding="utf-8")))
    gone, current = set(), None
    for line in usage.read_text(encoding="utf-8").splitlines():
        if not line.startswith(" "):
            current = line.rstrip(":") if line.endswith(":") else None
        elif current in named and line.strip().endswith("void <init>()"):
            gone.add(current)
    checked += 1
    bad += len(gone)
    print(f"{build}: {len(named)} classes named in the manifest, " + (f"constructor REMOVED: {sorted(gone)}" if gone else "all can be started"))
sys.exit(1 if bad or not checked else 0)
