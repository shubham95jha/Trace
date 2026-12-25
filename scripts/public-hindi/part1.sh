#!/usr/bin/env bash
# Part 1 in one go: today's model on the practice half, clean, harder and cut differently (decisions 940-954).
#   bash scripts/public-hindi/part1.sh <set folder> <unpacked RIRS folder>
# Three parts at a time (0.7 GB each); skips what is already there, so it can be started again after a stop.
set -u
P=$(cd ../../../speech-test/.venv/Scripts && pwd)/python.exe; S=$1; N=$2
go() { # condition cut take split
  ls "$S/cache/$4--$1--$2--today--3of3.npz" "$S/cache/$4--$1--$2--today--2of3.npz" "$S/cache/$4--$1--$2--today--1of3.npz" >/dev/null 2>&1 && return
  for k in 1 2 3; do "$P" -I scripts/public-hindi/evaluate.py run "$S" "$1" cut="$2" take="$3" split="$4" part=$k/3 noises="$N" & done; wait
}
for c in echo noise quiet two table; do go $c base 3 practice; done
for u in vad-0.4 vad-0.3 min-silence-0.5 min-speech-0.1 max-speech-10; do go table $u 3 practice; done
echo "part 1 runs done"
