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
cache_home="${working_directory}/.cartouche-cli-bench-cache-home"
parallel_cache_home="${working_directory}/.cartouche-cli-bench-parallel-cache-home"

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
        hyperfine --warmup 2 --runs 5 --export-json "${output%.json}-${name}.json" "$@"
    else
        hyperfine --warmup 2 --runs 5 "$@"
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
