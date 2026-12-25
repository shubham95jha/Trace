#!/usr/bin/env bash
# The whole test of the RNNT decoder, once the .nemo file is there (decision 950). About 30 minutes; run it through scripts/heavy.sh 3.
#   bash scripts/public-hindi/rnnt.sh <file.nemo> [first|all]
# first: which way of feeding back is right, on a few recordings. all: also the practice half and the user's 60 lines.
set -euo pipefail
M=$(cd ../../.. && pwd -W); H=$M/local-audio/public-hindi; P=$M/speech-test/.venv/Scripts/python.exe; X=$M/local-models/train-env/Scripts/python.exe
E=$M/local-audio/transcript-eval/car-2026-12-05; nemo=$1
run() { for k in 1 2 3; do "$P" -I scripts/public-hindi/evaluate.py run "$H/set" "$@" part=$k/3 noises="$H/unpacked/rirs" > /dev/null & done; wait; }
for feed in global local; do
  [ -d "$M/local-models/rnnt-$feed" ] || "$X" -I scripts/public-hindi/rnnt.py export "$nemo" "$M/local-models/rnnt-$feed" feed=$feed
done
mkdir -p "$H/few"
"$P" -I - "$H" <<'PY'
import json, sys
from pathlib import Path
h = Path(sys.argv[1]); few = {}
for r in map(json.loads, open(h / "set/manifest.jsonl", encoding="utf-8")):
    if r["split"] == "practice" and r["version"] != "v1" and r["kind"] != "read":
        few.setdefault(r["kind"], []).append(dict(r, wav="../set/" + r["wav"]))
(h / "few/manifest.jsonl").write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for k in few.values() for r in k[::8]), encoding="utf-8")
PY
for feed in global local; do for k in 1 2 3; do "$P" -I scripts/public-hindi/evaluate.py run "$H/few" clean part=$k/3 model="$M/local-models/rnnt-$feed" > /dev/null & done; wait; done
for k in 1 2 3; do "$P" -I scripts/public-hindi/evaluate.py run "$H/few" clean part=$k/3 > /dev/null & done; wait
"$P" -I scripts/public-hindi/evaluate.py score "$H/few" | cut -d'|' -f2,4,6-13
"$P" -I scripts/public-hindi/rnnt.py check "$M/local-models/rnnt-global" $(ls -d "$H"/set/audio/v5* | head -4)
[ "${2:-first}" = all ] || exit 0

best=$("$P" -I -c "
import json, sys
s = json.load(open(sys.argv[1])); print(min(('global', 'local'), key=lambda f: s[f'clean|base|rnnt-{f}|greedy|all']['wer']))" "$H/few/scores-practice.json")
R=$M/local-models/rnnt-$best; echo "going on with $best"
for c in clean table; do run $c take=3 model="$R"; run $c take=3 model="$R" sound=trained; done
TRACE_IC=$R SCORED_ONLY=1 JOBS=2 "$P" -I scripts/transcript-eval/replay.py "$E" ctc
"$P" -I scripts/public-hindi/evaluate.py score "$H/set" skip=v1 take=3 conditions=table,clean cuts=base | cut -d'|' -f2,4,6-13
"$P" -I scripts/public-hindi/paired.py "$H/set" "$E" | grep -E 'rnnt|better in'
"$P" -I scripts/public-hindi/sides.py "$E" ctc-rnnt-$best-scored
"$P" -I scripts/transcript-eval/score.py "$E" base null-1 null-2 null-3 null-4 ctc-scored ctc-rnnt-$best-scored | grep -E 'ctc|variant'
for r in ctc-scored ctc-rnnt-$best-scored; do echo "unsure words, $r"; "$P" -I scripts/transcript-eval/unsure.py "$E" $r | grep -i auc; done
