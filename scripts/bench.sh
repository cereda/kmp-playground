#!/usr/bin/env bash
# Runs the benchmark harness.
#   scripts/bench.sh jvm    [--records=500000 ...]
#   scripts/bench.sh native [--records=500000 ...]     (links and runs the binary for this machine)
set -eu
# JFR=/path/run.jfr records a flight-recorder profile. Gradle runs the benchmark inside the benchmarks/ directory, so a relative
# path would point somewhere else (and JFR then refuses to start): make it absolute, relative to where the user called us.
if [ -n "${JFR:-}" ]; then
  case "$JFR" in /*) ;; *) JFR="$PWD/$JFR" ;; esac
  mkdir -p "$(dirname "$JFR")"
  export JFR
fi
cd "$(dirname "$0")/.."
mode="${1:-jvm}"; shift || true

case "$mode" in
  jvm)
    # JFR=/path/run.jfr records a flight-recorder profile; look at it with scripts/jfr-top.sh
    # Gradle rejects an empty --args, so pass it only when there are arguments (plain "scripts/bench.sh jvm" runs everything).
    if [ "$#" -gt 0 ]; then
      ./gradlew -Pbench ${JFR:+-Pjfr="$JFR"} :benchmarks:jvmRun --args="$*"
    else
      ./gradlew -Pbench ${JFR:+-Pjfr="$JFR"} :benchmarks:jvmRun
    fi
    ;;
  native)
    case "$(uname -s)-$(uname -m)" in
      Linux-x86_64)  target=LinuxX64;   dir=linuxX64;   exe=benchmarks.kexe ;;
      Darwin-arm64)  target=MacosArm64; dir=macosArm64; exe=benchmarks.kexe ;;
      MINGW*|MSYS*)  target=MingwX64;   dir=mingwX64;   exe=benchmarks.exe  ;;
      *) echo "no native benchmark target for $(uname -s)-$(uname -m)"; exit 1 ;;
    esac
    ./gradlew -Pbench ":benchmarks:linkReleaseExecutable$target"
    "benchmarks/build/bin/$dir/releaseExecutable/$exe" "$@"
    ;;
  *) echo "usage: $0 jvm|native [options]"; exit 1 ;;
esac
