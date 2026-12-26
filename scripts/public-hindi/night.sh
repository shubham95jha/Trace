#!/usr/bin/env bash
# The long run (decision 953). Start it through scripts/heavy.sh 2; the same command goes on after any stop.
#   bash scripts/public-hindi/night.sh <minutes> [run=long-1] [list=train-long.jsonl] [two=1] [more train.py settings, as key=value]
# To stop it early: create the file STOP in the run's folder (it is removed at the next start). The laptop must be plugged in with its lid open:
# a closed lid puts Windows to sleep, and the app's keep-awake can't prevent that.
set -euo pipefail
M=$(cd ../../.. && pwd -W); H=$M/local-audio/public-hindi; R=$H/runs/${2:-long-1}
rm -f "$R/STOP"
"$M/local-models/train-env/Scripts/python.exe" -I scripts/public-hindi/train.py "$H/${3:-train-long.jsonl}" "$R" \
  passes=1 lr=1e-4 save=5 two="${4:-1}" minutes="${1:?how many minutes?}" sounds="$H/unpacked/rirs" "${@:5}"
