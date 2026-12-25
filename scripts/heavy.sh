#!/usr/bin/env bash
# Starts a heavy job only when this PC has the memory for it, and never two at the same moment.
#
#   scripts/heavy.sh <GB it needs> <command ...>
#   scripts/heavy.sh 4 ./gradlew --offline test assembleDebug assembleRelease > <file> 2>&1     (run it in the background)
#
# Why: the PC has 16 GB and up to four chats share it. On 25 Dec a full check and a training run began within two seconds of
# each other; each had looked at the free memory before, and together they left 1 GB.
# What jobs need: full check 4, Gemma E2B on the PC 3, Gemma E4B 5, Hindi training 2.
#
# It waits for its turn and the memory, runs the command and gives back its exit code. After HEAVY_WAIT minutes (60) of waiting
# it gives up with 75. After a start the gate stays shut for HEAVY_HOLD seconds (150), until the job has taken its memory.
set -u
need=${1:?how many GB does it need?}
shift
[ $# -gt 0 ] || { echo "heavy: no command" >&2; exit 64; }

gate="$(cygpath -u "${LOCALAPPDATA:?}")/Temp/trace-heavy-gate" # not /tmp: each chat has its own
hold=${HEAVY_HOLD:-150}
end=$((SECONDS + ${HEAVY_WAIT:-60} * 60))
free() { awk '/^MemFree/ { printf "%d", $2 / 1024 }' /proc/meminfo; } # MB

while :; do
  # Left behind by a chat that was closed while it held the gate.
  [ -n "$(find "$gate" -maxdepth 0 -mmin +10 2>/dev/null)" ] && rmdir "$gate" 2>/dev/null
  if mkdir "$gate" 2>/dev/null; then
    [ "$(free)" -ge $((need * 1024)) ] && break
    rmdir "$gate"
  fi
  if [ $SECONDS -ge $end ]; then
    echo "heavy: gave up, $(free) MB free, $need GB needed" >&2
    exit 75
  fi
  sleep $((10 + RANDOM % 10))
done

echo "heavy: $(date +%H:%M:%S) start, $(free) MB free: $*" >&2
"$@" &
job=$!
(
  for ((i = 0; i < hold; i++)); do
    kill -0 $job 2>/dev/null || break
    sleep 1
  done
  rmdir "$gate" 2>/dev/null
) &
wait $job
code=$?
echo "heavy: $(date +%H:%M:%S) end, exit code $code" >&2
exit $code
