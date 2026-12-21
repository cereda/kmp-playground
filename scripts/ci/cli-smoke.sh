#!/bin/sh
# SPDX-License-Identifier: BSD-3-Clause

set -eu

if [ "$#" -ne 3 ]; then
    echo "usage: $0 VERSION ZIP_PATH WORK_DIR" >&2
    exit 64
fi

version=$1
zip_path=$2
work_dir=$3

if [ -z "$version" ]; then
    echo "The expected version must not be empty." >&2
    exit 64
fi
if [ ! -f "$zip_path" ]; then
    echo "The distribution archive does not exist: $zip_path" >&2
    exit 1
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

(
    cd "$work_dir"
    jar xf "$zip_path"
)

app_home="$work_dir/cartouche-${version}-jvm"
launcher="$app_home/bin/cartouche"
shadow_jar="$app_home/cartouche-with-deps-${version}.jar"
if [ ! -f "$launcher" ]; then
    echo "The extracted distribution is missing $launcher." >&2
    exit 1
fi
if [ ! -f "$shadow_jar" ]; then
    echo "The extracted distribution is missing $shadow_jar." >&2
    exit 1
fi

request_file="$work_dir/invalid-request.json"
cat > "$request_file" <<'JSON'
{"schemaVersion":1,"plans":[{"backend":"texdef","session":{"target":{"format":"plain","engine":"pdf"}},"queries":[{"kind":"pgf-key","path":"/key"}]}]}
JSON
malformed_file="$work_dir/malformed-request.json"
printf '%s\n' '{not json' > "$malformed_file"

run_cli() {
    mode=$1
    shift
    case "$mode" in
        launcher) sh "$launcher" "$@" ;;
        shadow) java -jar "$shadow_jar" "$@" ;;
        *)
            echo "Unknown smoke-test mode: $mode" >&2
            exit 64
            ;;
    esac
}

check_cli() {
    mode=$1
    version_output=$(run_cli "$mode" --version)
    if [ "$version_output" != "$version" ]; then
        echo "Expected $mode --version to print '$version', got '$version_output'." >&2
        exit 1
    fi

    help_output=$(run_cli "$mode" --help)
    for command in inspect meaning value origin source definitions components environment pgf metadata request capabilities cache version repl edit completion; do
        case "$help_output" in
            *"$command"*) ;;
            *)
                echo "The $mode root help does not mention '$command'." >&2
                exit 1
                ;;
        esac
    done

    for option in --jobs --progress --animation --unicode; do
        case "$help_output" in
            *"$option"*) ;;
            *)
                echo "The $mode root help does not mention '$option'." >&2
                exit 1
                ;;
        esac
    done

    case "$mode" in
        launcher) cache_output=$(XDG_CACHE_HOME="$work_dir/cache-home" sh "$launcher" cache status) ;;
        shadow) cache_output=$(XDG_CACHE_HOME="$work_dir/cache-home" java -jar "$shadow_jar" cache status) ;;
    esac
    case "$cache_output" in
        *directory:*entries:*)
            ;;
        *)
            echo "The $mode cache status output is missing expected fields." >&2
            exit 1
            ;;
    esac

    for shell in bash zsh fish; do
        completion_output=$(run_cli "$mode" completion "$shell")
        case "$completion_output" in
            *cartouche*) ;;
            *)
                echo "The $mode $shell completion script does not mention cartouche." >&2
                exit 1
                ;;
        esac
    done

    set +e
    run_cli "$mode" completion powershell >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected $mode unsupported completion shell to exit 2, got $status." >&2
        exit 1
    fi

    set +e
    run_cli "$mode" --progress maybe meaning >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected $mode invalid progress policy to exit 2, got $status." >&2
        exit 1
    fi

    set +e
    run_cli "$mode" --animation maybe meaning >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected $mode invalid animation policy to exit 2, got $status." >&2
        exit 1
    fi

    set +e
    run_cli "$mode" --unicode maybe meaning >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected $mode invalid unicode policy to exit 2, got $status." >&2
        exit 1
    fi

    command_help=$(run_cli "$mode" meaning --help)
    case "$command_help" in
        *--temporary-directory*) ;;
        *)
            echo "The $mode meaning help does not mention --temporary-directory." >&2
            exit 1
            ;;
    esac
    for option in --product --component; do
        case "$command_help" in
            *"$option"*) ;;
            *)
                echo "The $mode meaning help does not mention '$option'." >&2
                exit 1
                ;;
        esac
    done
    case "$command_help" in
        *--tempdir*)
            echo "The $mode meaning help unexpectedly mentions --tempdir." >&2
            exit 1
            ;;
        *) ;;
    esac

    set +e
    run_cli "$mode" meaning >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected $mode missing argument to exit 2, got $status." >&2
        exit 1
    fi

    set +e
    run_cli "$mode" request "$request_file" >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected $mode invalid request document to exit 2, got $status." >&2
        exit 1
    fi

    set +e
    run_cli "$mode" request "$malformed_file" >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected $mode malformed JSON to exit 2, got $status." >&2
        exit 1
    fi

    components_output=$(run_cli "$mode" components --target latex --package amsmath)
    case "$components_output" in
        *"package: amsmath"*) ;;
        *)
            echo "The $mode components output is missing the selected package." >&2
            exit 1
            ;;
    esac

    repl_output=$(printf 'components --target plain\r\nexit\r\n' | run_cli "$mode" repl)
    case "$repl_output" in
        *"target: plain"*) ;;
        *)
            echo "The $mode repl output is missing the components result." >&2
            exit 1
            ;;
    esac

    set +e
    printf '\303(' | run_cli "$mode" repl >/dev/null 2>&1
    status=$?
    set -e
    if [ "$status" -ne 2 ]; then
        echo "Expected $mode malformed UTF-8 repl input to exit 2, got $status." >&2
        exit 1
    fi

    echo "CLI smoke test passed for $mode with version $version."
}

check_cli launcher
check_cli shadow
