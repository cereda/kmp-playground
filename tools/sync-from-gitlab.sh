#!/usr/bin/env bash
# SPDX-License-Identifier: BSD-3-Clause
# Refreshes this repository's copy of the library from a local GitLab checkout.
#
# The bed carries the library's source so the lanes in .github/workflows can
# build it; GitLab stays the source of truth, and this script is the copy's
# refresh. The workflow and this tools/ directory are the bed's own, so the
# refresh leaves them alone.
#
# Usage:
#   tools/sync-from-gitlab.sh [path-to-the-library-checkout]
#   TREASUREMAP_SOURCE=/path/to/treasuremap tools/sync-from-gitlab.sh
#
# The default is the checkout beside the bed.
set -euo pipefail

bed="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source_repo="${1:-${TREASUREMAP_SOURCE:-$bed/../treasuremap}}"

if [ ! -f "$source_repo/settings.gradle.kts" ]; then
  echo "the source is not a TreasureMap checkout: $source_repo" >&2
  exit 2
fi

# the build's own outputs never travel; the bed's own files (the workflow and
# this directory) are the bed's, not the library's, so they are not deleted
rsync -a --delete \
  --exclude='/.git/' \
  --exclude='/.gradle/' \
  --exclude='/.konan/' \
  --exclude='/.kotlin/' \
  --exclude='/.idea/' \
  --exclude='build/' \
  --exclude='node_modules/' \
  --exclude='/.github/' \
  --exclude='/tools/' \
  "$source_repo/" "$bed/"

git -C "$bed" status --short
