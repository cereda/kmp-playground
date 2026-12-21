#!/bin/sh
# SPDX-License-Identifier: BSD-3-Clause

set -eu

if ! command -v hyperfine >/dev/null 2>&1; then
    echo "hyperfine is required for CLI benchmarks." >&2
    exit 69
fi

if [ "$#" -lt 1 ] || [ "$#" -gt 3 ]; then
    echo "usage: $0 CLI_COMMAND [OUTPUT_JSON] [WORKING_DIRECTORY]" >&2
    exit 64
fi

cli=$1
output=${2:-}
working_directory=${3:-.}
warmup=${CARTOUCHE_BENCH_WARMUP:-2}
runs=${CARTOUCHE_BENCH_RUNS:-5}
cache_home="${working_directory}/.cartouche-cli-bench-cache-home"
parallel_cache_home="${working_directory}/.cartouche-cli-bench-parallel-cache-home"
value_cache_home="${working_directory}/.cartouche-cli-bench-value-cache-home"
inspect_cache_home="${working_directory}/.cartouche-cli-bench-inspect-cache-home"
latex_cache_home="${working_directory}/.cartouche-cli-bench-latex-cache-home"

if [ -n "$output" ]; then
    mkdir -p "$(dirname "$output")"
fi

# Keep the benchmark workload explicit and reproducible. The full inspection
# comparisons require an installed TeX system; startup measurements do not.
run_hyperfine() {
    name=$1
    shift
    echo "== ${name} =="
    if [ -n "$output" ]; then
        hyperfine --warmup "$warmup" --runs "$runs" --export-json "${output%.json}-${name}.json" "$@"
    else
        hyperfine --warmup "$warmup" --runs "$runs" "$@"
    fi
}

run_hyperfine startup \
    "$cli --version" \
    "$cli --help"

rm -rf "$cache_home"
run_hyperfine cold-cache \
    --prepare "rm -rf '$cache_home'" \
    "env XDG_CACHE_HOME='$cache_home' $cli --backend engine meaning --target plain --engine pdf noindent"

run_hyperfine warm-cache \
    "env XDG_CACHE_HOME='$cache_home' $cli --backend engine meaning --target plain --engine pdf noindent"

rm -rf "$parallel_cache_home"
run_hyperfine parallel \
    --prepare "rm -rf '$parallel_cache_home'" \
    "env XDG_CACHE_HOME='$parallel_cache_home' $cli --backend engine --jobs 1 meaning --target plain --engine pdf noindent parindent textwidth hsize" \
    "env XDG_CACHE_HOME='$parallel_cache_home' $cli --backend engine --jobs 2 meaning --target plain --engine pdf noindent parindent textwidth hsize" \
    "env XDG_CACHE_HOME='$parallel_cache_home' $cli --backend engine --jobs 4 meaning --target plain --engine pdf noindent parindent textwidth hsize"

rm -rf "$value_cache_home"
run_hyperfine engine-value-cold \
    --prepare "rm -rf '$value_cache_home'" \
    "env XDG_CACHE_HOME='$value_cache_home' $cli --backend engine value --target plain --engine pdf hsize"

# Inspect intentionally reports partial semantic failures for non-value control
# sequences; --ignore-failure keeps measuring the complete cold inspection.
rm -rf "$inspect_cache_home"
run_hyperfine engine-inspect-cold \
    --ignore-failure \
    --prepare "rm -rf '$inspect_cache_home'" \
    "env XDG_CACHE_HOME='$inspect_cache_home' $cli --backend engine inspect --target latex --engine pdf section"

rm -rf "$latex_cache_home"
run_hyperfine engine-latex-origin-source \
    --prepare "rm -rf '$latex_cache_home'" \
    "env XDG_CACHE_HOME='$latex_cache_home' $cli --backend engine origin --target latex --engine pdf section" \
    "env XDG_CACHE_HOME='$latex_cache_home' $cli --backend engine source --target latex --engine pdf section"
