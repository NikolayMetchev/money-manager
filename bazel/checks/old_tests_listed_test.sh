#!/usr/bin/env bash
# Fails when a test of the old app is added without being in docs/v2/plan/tests-by-name.txt, or is gone without a test of v2
# that covers it. The work is in Kotlin: tools/repo-scripts, TestList.kt.
# $1 is a file at the repository's root: the test runs unsandboxed (see BUILD.bazel), so its runfiles link to the tree.
# $2 is the repository's script tool.
set -euo pipefail
root=$(dirname "$(readlink -f "$1")")
exec "$2" check-tests "$root"
