#!/usr/bin/env bash
# Slice a Hermes pet spritesheet into the frames the phone pet animates.
# Sheet layout (same as the desktop app): 8 columns x 9 rows of 192x208 frames,
# rows in this order:
#   idle, running-right, running-left, waving, jumping, failed, waiting, running, review
# usage: bash make-pet-frames.sh [spritesheet.webp]
set -euo pipefail
VA="$(cd "$(dirname "$0")" && pwd)"
SHEET="${1:-$HOME/.hermes/pets/s0uthpaw/spritesheet.webp}"
OUT="$VA/app/assets/pet"
mkdir -p "$OUT"
for spec in idle:0 waving:3 jumping:4 failed:5 waiting:6 running:7; do
  row="${spec#*:}"; name="${spec%:*}"
  for i in 0 1 2 3 4 5; do
    magick "$SHEET" -crop "192x208+$((i*192))+$((row*208))" +repage -strip "$OUT/${name}_${i}.png"
  done
done
echo "frames in $OUT: $(ls "$OUT" | wc -l)"
