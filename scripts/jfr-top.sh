#!/usr/bin/env bash
# Summarizes a Java Flight Recorder file: where did the CPU time go?
#
#   JFR=/tmp/run.jfr scripts/bench.sh jvm --records=1000000 --only=tablewrite     # record
#   scripts/jfr-top.sh /tmp/run.jfr [lines-per-table]                              # read
#
# Prints how the samples split between the writer, flushing, compaction and readers, the hot methods overall and per role
# ("self": where the thread was running), and the methods that appear anywhere in a stack ("inclusive").
# It runs scripts/JfrTop.java with `java`, so it needs a JDK (not the separate `jfr` tool, which is often missing from PATH).
set -eu
file="${1:?usage: jfr-top.sh file.jfr [lines]}"
exec java "$(dirname "$0")/JfrTop.java" "$file" "${2:-20}"
