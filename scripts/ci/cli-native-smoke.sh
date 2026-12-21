#!/bin/sh
# SPDX-License-Identifier: BSD-3-Clause

set -eu

if [ "$#" -ne 4 ]; then
    echo "usage: $0 VERSION ZIP_PATH EXECUTABLE_NAME WORK_DIR" >&2
    exit 64
fi

version=$1
zip_path=$2
executable_name=$3
work_dir=$4

if [ -z "$version" ]; then
    echo "The expected version must not be empty." >&2
    exit 64
fi
if [ ! -f "$zip_path" ]; then
    echo "The native distribution archive does not exist: $zip_path" >&2
    exit 1
fi
if [ -z "$executable_name" ]; then
    echo "The native executable name must not be empty." >&2
    exit 64
fi
if [ -z "$work_dir" ]; then
    echo "The smoke-test work directory must not be empty." >&2
    exit 64
fi

rm -rf "$work_dir"
mkdir -p "$work_dir"
cleanup() {
    rm -rf "$work_dir"
}
trap cleanup EXIT HUP INT TERM

archive_name=$(basename "$zip_path")
app_folder=${archive_name%.zip}
if command -v unzip >/dev/null 2>&1; then
    unzip -q "$zip_path" -d "$work_dir"
else
    (
        cd "$work_dir"
        jar xf "$zip_path"
    )
    chmod +x "$work_dir/$app_folder/bin/$executable_name"
fi

app_home="$work_dir/$app_folder"
executable="$app_home/bin/$executable_name"
if [ ! -f "$executable" ]; then
    echo "The extracted native distribution is missing $executable." >&2
    exit 1
fi
if [ ! -x "$executable" ]; then
    echo "The extracted native executable is not executable: $executable." >&2
    exit 1
fi

request_file="$work_dir/invalid-request.json"
cat > "$request_file" <<'JSON'
{"schemaVersion":1,"plans":[{"backend":"texdef","session":{"target":{"format":"plain","engine":"pdf"}},"queries":[{"kind":"pgf-key","path":"/key"}]}]}
JSON
malformed_file="$work_dir/malformed-request.json"
printf '%s\n' '{not json' > "$malformed_file"
valid_shape_file="$work_dir/valid-shape.json"
cat > "$valid_shape_file" <<'JSON'
{"schemaVersion":1}
JSON

run_cli() {
    "$executable" "$@"
}

version_output=$(run_cli --version)
if [ "$version_output" != "$version" ]; then
    echo "Expected native --version to print '$version', got '$version_output'." >&2
    exit 1
fi

help_output=$(run_cli --help)
for command in inspect meaning value origin source definitions components environment pgf metadata request capabilities cache version repl edit completion; do
    case "$help_output" in
        *"$command"*) ;;
        *)
            echo "The native root help does not mention '$command'." >&2
            exit 1
            ;;
    esac
done

for option in --jobs --progress --animation --unicode; do
    case "$help_output" in
        *"$option"*) ;;
        *)
            echo "The native root help does not mention '$option'." >&2
            exit 1
            ;;
    esac
done

cache_output=$(XDG_CACHE_HOME="$work_dir/cache-home" run_cli cache status)
case "$cache_output" in
    *directory:*entries:*)
        ;;
    *)
        echo "The native cache status output is missing expected fields." >&2
        exit 1
        ;;
esac

for shell in bash zsh fish; do
    completion_output=$(run_cli completion "$shell")
    case "$completion_output" in
        *cartouche*) ;;
        *)
            echo "The native $shell completion script does not mention cartouche." >&2
            exit 1
            ;;
    esac
done

set +e
run_cli completion powershell >/dev/null 2>&1
status=$?
set -e
if [ "$status" -ne 2 ]; then
    echo "Expected native unsupported completion shell to exit 2, got $status." >&2
    exit 1
fi

for option in --progress --animation --unicode; do
    set +e
    run_cli "$option" maybe meaning >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected native invalid $option policy to exit 2, got $status." >&2
        exit 1
    fi
done

command_help=$(run_cli meaning --help)
case "$command_help" in
    *--temporary-directory*) ;;
    *)
        echo "The native meaning help does not mention --temporary-directory." >&2
        exit 1
        ;;
esac
for option in --product --component; do
    case "$command_help" in
        *"$option"*) ;;
        *)
            echo "The native meaning help does not mention '$option'." >&2
            exit 1
            ;;
    esac
done
case "$command_help" in
    *--tempdir*)
        echo "The native meaning help unexpectedly mentions --tempdir." >&2
        exit 1
        ;;
    *) ;;
esac

set +e
run_cli meaning >/dev/null 2>&1
status=$?
set -e
if [ "$status" -ne 2 ]; then
    echo "Expected native missing argument to exit 2, got $status." >&2
    exit 1
fi

set +e
run_cli request "$request_file" >/dev/null 2>&1
status=$?
set -e
if [ "$status" -ne 2 ]; then
    echo "Expected native invalid request document to exit 2, got $status." >&2
    exit 1
fi

set +e
run_cli request "$malformed_file" >/dev/null 2>&1
status=$?
set -e
if [ "$status" -ne 2 ]; then
    echo "Expected native malformed JSON to exit 2, got $status." >&2
    exit 1
fi

set +e
run_cli request "$work_dir/missing-request.json" >/dev/null 2>&1
status=$?
set -e
if [ "$status" -ne 3 ]; then
    echo "Expected native missing request file to exit 3, got $status." >&2
    exit 1
fi

set +e
run_cli request - < "$valid_shape_file" >/dev/null 2>&1
status=$?
set -e
if [ "$status" -ne 2 ]; then
    echo "Expected native request from standard input to be decoded and exit 2, got $status." >&2
    exit 1
fi

set +e
printf '\303(' | run_cli request - >/dev/null 2>&1
status=$?
set -e
if [ "$status" -ne 2 ]; then
    echo "Expected native malformed UTF-8 request to exit 2, got $status." >&2
    exit 1
fi

components_output=$(run_cli components --target latex --package amsmath)
case "$components_output" in
    *"package: amsmath"*) ;;
    *)
        echo "The native components output is missing the selected package." >&2
        exit 1
        ;;
esac

repl_output=$(printf 'components --target plain\r\nexit\r\n' | run_cli repl)
case "$repl_output" in
    *"target: plain"*) ;;
    *)
        echo "The native repl output is missing the components result." >&2
        exit 1
        ;;
esac

set +e
printf '\303(' | run_cli repl >/dev/null 2>&1
status=$?
set -e
if [ "$status" -ne 2 ]; then
    echo "Expected native malformed UTF-8 repl input to exit 2, got $status." >&2
    exit 1
fi

echo "Native CLI smoke test passed with version $version."
