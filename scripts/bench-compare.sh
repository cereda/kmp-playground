#!/usr/bin/env bash
# Compares TreasureMap with RocksDB, SQLite and H2 MVStore on the JVM, with the same data and the same machine.
#   scripts/bench-compare.sh [--records=500000 --engines=treasuremap,rocksdb ...]     (--help lists the options)
set -eu
cd "$(dirname "$0")/.."
# Gradle rejects an empty --args, so pass it only when there are arguments.
if [ "$#" -gt 0 ]; then
  ./gradlew -Pcompare :benchmarks-compare:jvmRun --args="$*"
else
  ./gradlew -Pcompare :benchmarks-compare:jvmRun
fi
