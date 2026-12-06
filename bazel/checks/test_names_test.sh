#!/usr/bin/env bash
# Fails when a backticked test name uses a character a platform's test compile rejects. Kotlin and the JVM accept
# them, so `bazel test //...` passes locally and only the native or instrumented CI job fails, which turns main red
# (and so uploads no coverage). `commonTest` (and native/nonJvm) names run on Kotlin/Native, which rejects `,`, `(`
# and `)`; a directory shared with a device test (`# gazelle:kmp_device_test_srcs`) is dexed too, which rejects `'`.
# $1 is a file at the repository's root: the test runs unsandboxed (see BUILD.bazel), so its runfiles link to the tree.
set -euo pipefail
root=$(dirname "$(readlink -f "$1")")
cd "$root"
bad=0

# git grep exits 1 for no match and 2 or more for an error, which fails the test (set -e) instead of passing it.
search() {
  local status=0
  git grep -nIE "$1" -- "${@:2}" || status=$?
  if [ "$status" -gt 1 ]; then
    exit "$status"
  fi
  [ "$status" -eq 0 ]
}

name='^[[:space:]]*fun `[^`]*'
if search "${name}[,()][^\`]*\`" '*/src/commonTest/*.kt' '*/src/nativeTest/*.kt' '*/src/nonJvmTest/*.kt'; then
  echo "Test names above contain ',' '(' or ')', which Kotlin/Native rejects: reword them." >&2
  bad=1
fi

# The directories a BUILD file shares with its device test, relative to that BUILD file's package.
while IFS=: read -r build _ line; do
  pkg=$(dirname "$build")
  for dir in ${line#*kmp_device_test_srcs}; do
    if search "${name}['][^\`]*\`" "$pkg/$dir"; then
      echo "Test names above contain an apostrophe, which Android dexing rejects (shared with a device test): reword them." >&2
      bad=1
    fi
  done
done < <(git grep -nE '^# gazelle:kmp_device_test_srcs' -- '*BUILD.bazel')

[ "$bad" -eq 0 ]
