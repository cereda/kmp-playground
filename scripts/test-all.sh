#!/usr/bin/env bash
# Runs the test suite on every target this machine can run, and prints a summary.
# Usage:  scripts/test-all.sh            (uses ./gradlew)
#         scripts/test-all.sh -Pbrowser  also run the browser suites (jsBrowserTest, wasmJsBrowserTest; needs a
#                                        real Chromium; as root the launcher needs the no-sandbox recipe)
set -u
cd "$(dirname "$0")/.."

browser=false
for a in "$@"; do
  case "$a" in
    -Pbrowser|--browser) browser=true ;;
    *) echo "unknown argument '$a' (try -Pbrowser)"; exit 2 ;;
  esac
done

tasks=(:treasuremap:jvmTest :treasuremap:jsNodeTest :treasuremap:wasmJsNodeTest)
case "$(uname -s)" in
  Linux)  tasks+=(:treasuremap:linuxX64Test) ;;
  Darwin) tasks+=(macosArm64Test iosSimulatorArm64Test) ;;
  MINGW*|MSYS*|CYGWIN*) tasks+=(mingwX64Test) ;;
esac
if $browser; then tasks+=(jsBrowserTest wasmJsBrowserTest); fi

declare -a results
failed=0
for t in "${tasks[@]}"; do
  echo "=== $t"
  if ./gradlew "$t" --rerun -q $([ "$browser" = true ] && echo -Pbrowser); then results+=("PASS  $t"); else results+=("FAIL  $t"); failed=1; fi
done

# The cross targets cannot run their suites on this machine (the Kotlin/Native toolchain cross-compiles them
# from here, though — no Apple or Windows machine needed), so verify they still COMPILE: main and test sources.
cross=(:treasuremap:compileTestKotlinLinuxArm64 :treasuremap:compileTestKotlinMacosArm64 :treasuremap:compileTestKotlinIosArm64 :treasuremap:compileTestKotlinIosSimulatorArm64 :treasuremap:compileTestKotlinMingwX64)
echo "=== ${cross[*]} (compile smoke: library + suite sources for the cross targets)"
if ./gradlew "${cross[@]}" -q; then results+=("PASS  cross-target compile smoke (5 targets)"); else results+=("FAIL  cross-target compile smoke"); failed=1; fi

echo
echo "================ summary ================"
printf '%s\n' "${results[@]}"
exit $failed
