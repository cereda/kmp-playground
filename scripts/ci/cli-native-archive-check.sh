#!/bin/sh
# SPDX-License-Identifier: BSD-3-Clause

set -eu

if [ "$#" -ne 3 ]; then
    echo "usage: $0 VERSION ZIP_PATH EXECUTABLE_NAME" >&2
    exit 64
fi

version=$1
zip_path=$2
executable_name=$3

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

archive_name=$(basename "$zip_path")
folder=${archive_name%.zip}
case "$archive_name" in
    "cartouche-${version}-"*.zip)
        ;;
    *)
        echo "Unexpected native archive name: $archive_name" >&2
        exit 1
        ;;
esac

entries=$(jar tf "$zip_path" | tr -d '\r' | sort)
expected=$(printf '%s\n' "$folder/" "$folder/bin/" "$folder/bin/$executable_name" | sort)
if [ "$entries" != "$expected" ]; then
    echo "Unexpected entries in $archive_name:" >&2
    printf '%s\n' "$entries" >&2
    exit 1
fi

if command -v zipinfo >/dev/null 2>&1; then
    if ! zipinfo -l "$zip_path" | grep -Eq -- "^-rwxr-xr-x .*[[:space:]]$folder/bin/$executable_name$"; then
        echo "The native executable in $archive_name is not marked executable." >&2
        exit 1
    fi
fi

echo "Native archive check passed for $archive_name."
