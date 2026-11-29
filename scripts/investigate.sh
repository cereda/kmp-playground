#!/usr/bin/env bash
# Runs the whole performance investigation, one experiment after another, and keeps every log.
#
#   scripts/investigate.sh [directory-for-the-databases] [all|profiles|memtable]   # default directory: payload/
#
#   all        (default) everything, about 12 minutes
#   profiles   only the table-writing run and the two flight-recorder profiles, about 3 minutes
#   memtable   memtable size x frozen-memtable queue length, ascending and random keys, about 6 minutes: the data for the default
#
# Takes about 12 minutes and needs ~2 GB of free disk (every run deletes its data when it finishes). Plug the laptop in,
# close heavy applications, and put the directory on the disk you actually care about.
#
# Logs and flight-recorder profiles go to bench-results/<timestamp>/ ; paste the summary at the end (and, if you can,
# the files in that directory) when you want the results interpreted.
set -u
cd "$(dirname "$0")/.."
DIR="${1:-payload/}"
WHAT="${2:-all}"
OUT="$PWD/bench-results/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT"

show='platform:|keys=|memtable=|scale\.load total|scale\.read\.hit|scale\.read\.miss|scale\.compactAll|tablewrite\.|durability\.'

# run <name> <command...>: stop the Gradle daemon first (a leftover one steals CPU), keep the full log, show the key lines
run() {
  local name="$1"; shift
  echo; echo "=== $name ==="
  ./gradlew --stop >/dev/null 2>&1
  "$@" > "$OUT/$name.log" 2>&1 || echo "  (the command exited with an error: see $OUT/$name.log)"
  grep -E "$show" "$OUT/$name.log" | sed -E 's/ {2,}/  /g'
}

large="scripts/bench-large.sh jvm --dir=$DIR"

if [ "$WHAT" = all ]; then
  # 1. the baseline, run twice: the difference between the two is the noise you have to beat
  run 01-ascending-default       $large
  run 02-ascending-repeat        $large

  # 2. random key order: every flushed table now overlaps all the others
  run 03-random-default          $large --key-order=random
  run 04-random-memtable64       $large --key-order=random --memtable-mb=64
  run 05-random-compactors4      $large --key-order=random --compaction-threads=4

  # 3. tuning knobs with ascending keys
  run 06-memtable16              $large --memtable-mb=16
  run 07-memtable32              $large --memtable-mb=32
  run 08-block16kb               $large --block-kb=16
  run 09-compactors3             $large --compaction-threads=3
  run 10-compactors4             $large --compaction-threads=4

  # 4. what an fsync per commit costs
  run 11-durability              scripts/bench.sh jvm --only=durability --dir="$DIR"
fi

if [ "$WHAT" = memtable ]; then
  # the memory budget is (1 active + max-frozen) memtables, so 8 MiB x (1+4) = 40 MiB is today's default; 16 MiB x (1+2) = 48 MiB is the candidate
  run 20-mt8-frozen4             $large --memtable-mb=8  --max-frozen=4
  run 21-mt16-frozen2            $large --memtable-mb=16 --max-frozen=2
  run 22-mt16-frozen4            $large --memtable-mb=16 --max-frozen=4
  run 23-mt32-frozen2            $large --memtable-mb=32 --max-frozen=2
  run 24-mt8-frozen4-random      $large --memtable-mb=8  --max-frozen=4 --key-order=random
  run 25-mt16-frozen2-random     $large --memtable-mb=16 --max-frozen=2 --key-order=random
  run 26-mt32-frozen2-random     $large --memtable-mb=32 --max-frozen=2 --key-order=random
fi

# 5. table writing in isolation, and where the CPU goes (flight-recorder profiles)
if [ "$WHAT" = all ] || [ "$WHAT" = profiles ]; then
export JFR="$OUT/tablewrite.jfr"
run 12-tablewrite              scripts/bench.sh jvm --records=1000000 --only=tablewrite --dir="$DIR"
export JFR="$OUT/sustained-ascending.jfr"
run 13-profile-ascending       $large --records=5000000
export JFR="$OUT/sustained-random.jfr"
run 14-profile-random          $large --records=5000000 --key-order=random
unset JFR
fi

for p in tablewrite sustained-ascending sustained-random; do
  if [ -f "$OUT/$p.jfr" ]; then
    echo; echo "=== profile: $p ==="
    scripts/jfr-top.sh "$OUT/$p.jfr" 18 2>&1 | tee "$OUT/$p-profile.txt"
  fi
done

echo; echo "================ summary: sustained load (10M records unless noted) ================"
for f in "$OUT"/*.log; do
  l=$(grep -m1 "scale.load total" "$f" || true)
  peak=$(grep -o 'heap=[0-9.]* MiB' "$f" | sed -E 's/heap=([0-9.]+) MiB/\1/' | sort -n | tail -1)
  [ -n "$l" ] && printf "%-26s %s | heap at slice ends, max %s MiB\n" "$(basename "$f" .log)" \
    "$(echo "$l" | sed -E 's/.* ([0-9,]+) ops\/s +write stalls: ([^;]*); .*= ([0-9.]+x) write amplification.*/\1 records\/s | stalls \2 | write amp \3/')" "$peak"
done
echo; echo "everything is in $OUT"
