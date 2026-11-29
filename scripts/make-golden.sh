#!/usr/bin/env bash
# Regenerates the golden databases used by GoldenTest.
#
# Do this ONLY when you are deliberately changing the on-disk format. The golden files are the proof that databases
# written by older versions still open; regenerating them throws that proof away. Review and commit the result.
set -eu
cd "$(dirname "$0")/.."
./gradlew :treasuremap:jvmTest --rerun --tests 'org.islandoftex.treasuremap.GoldenTest.regenerateGolden' -PupdateGolden=true
echo
echo "Golden databases are in treasuremap/src/jvmTest/resources/golden : review them and commit."
