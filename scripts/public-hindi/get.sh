#!/usr/bin/env bash
# Downloads public files and resumes after a break (decisions 940-954). Only with the user's yes, only the approved URLs.
#   bash scripts/public-hindi/get.sh <folder> <https url> [<https url> ...]
# Each file is checked against the size the server states; size and SHA-256 go into <folder>/FILES.tsv. Run it again to go on.
set -u
dir=$1; shift
for url in "$@"; do
  f="$dir/${url##*/}"
  want=$(curl -fsSI --retry 8 --retry-delay 10 --proto '=https' "$url" | tr -d '\r' | awk 'tolower($1)=="content-length:"{print $2}')
  [ -n "$want" ] || { echo "no size for $url"; exit 1; }
  for try in $(seq 1 200); do
    have=$(stat -c %s "$f" 2>/dev/null || echo 0)
    [ "$have" -ge "$want" ] && break
    curl -fsS --proto '=https' --speed-limit 1000 --speed-time 60 -C - -o "$f" "$url" || { echo "$(date +%T) break at $(stat -c %s "$f" 2>/dev/null || echo 0) of $want"; sleep 15; }
  done
  have=$(stat -c %s "$f")
  [ "$have" = "$want" ] || { echo "WRONG SIZE $f: $have of $want"; exit 1; }
  sum=$(sha256sum "$f" | cut -d' ' -f1)
  printf '%s\t%s\t%s\t%s\n' "${url##*/}" "$have" "$sum" "$url" >> "$dir/FILES.tsv"
  echo "$(date +%T) ok ${url##*/} $have $sum"
done
