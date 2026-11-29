#!/usr/bin/env bash
# Large-scale run: does TreasureMap stay fast and bounded in memory as the database grows?
#
#   scripts/bench-large.sh [jvm|native] [extra options]
#
# Defaults to 10,000,000 records (about 1.1 GB of user data, ~290 MiB on disk with LZ4), loaded in ten slices, with a
# line per slice showing the rate, the number of tables, the disk size and the heap. Needs ~2 GB free disk space.
# Use --dir=/path to put the data on the disk you actually want to measure (not a RAM-backed /tmp).
set -eu
mode="${1:-jvm}"; shift || true
exec "$(dirname "$0")/bench.sh" "$mode" --records=10000000 --reads=500000 --only=scale "$@"
