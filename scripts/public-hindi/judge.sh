#!/usr/bin/env bash
# Finishes a training run and measures it: table and clean (a third of the practice half), then the user's 60 lines.
# OWN=0 leaves the user's lines out: for choosing between recipes, which must never happen on the exam.
#   bash scripts/public-hindi/judge.sh <run folder> <segments.jsonl> <name> <minutes> [mix ...]
set -uo pipefail
M=$(cd ../../.. && pwd -W); H=$M/local-audio/public-hindi; P=$M/speech-test/.venv/Scripts/python.exe; X=$M/local-models/train-env/Scripts/python.exe
E=$M/local-audio/transcript-eval/car-2026-12-05; run=$1; seg=$2; name=$3; min=$4; shift 4
"$X" -I scripts/public-hindi/train.py "$seg" "$run" minutes=$min 2>&1 | grep -vE 'step [0-9]*[1-9]/' | tail -12 || { echo "training failed"; exit 1; }
runs=""
for mix in "${@:-1.0}"; do
  out=$M/local-models/$name-mix$mix
  "$X" -I scripts/public-hindi/train.py export "$run" "$out" mix=$mix || exit 1
  for c in table clean; do
    for k in 1 2 3; do "$P" -I scripts/public-hindi/evaluate.py run "$H/set" $c take=3 part=$k/3 model="$out" noises="$H/unpacked/rirs" > /dev/null & done; wait
  done
  [ "${OWN:-1}" = 0 ] && continue
  TRACE_IC=$out SCORED_ONLY=1 JOBS=2 "$P" -I scripts/transcript-eval/replay.py "$E" ctc
  runs="$runs ctc-$name-mix$mix-scored"
done
"$P" -I scripts/public-hindi/evaluate.py score "$H/set" skip=v1 take=3 conditions=table,clean cuts=base | cut -d'|' -f2,4,6-13
if [ "${OWN:-1}" = 0 ]; then "$P" -I scripts/public-hindi/paired.py "$H/set"; echo "judged $name"; exit; fi
"$P" -I scripts/public-hindi/paired.py "$H/set" "$E"
"$P" -I scripts/public-hindi/sides.py "$E" $runs
"$P" -I scripts/transcript-eval/score.py "$E" base null-1 null-2 null-3 null-4 ctc-scored $runs | grep -E 'ctc|variant'
echo "judged $name"
