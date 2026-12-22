#!/usr/bin/env bash
# Fails when the new app (core/, pages/, screens/) uses code of the old one (app/) that goes once the new one takes its
# place, or the old app uses the new one (docs/v2/plan). Every BUILD file names its direct dependencies: Gazelle writes
# them, and strict deps stops code from reaching any other.
# $1 is a file at the repository's root: the test runs unsandboxed (see BUILD.bazel), so its runfiles link to the tree.
set -euo pipefail
root=$(dirname "$(readlink -f "$1")")
cd "$root"
bad=0

# What stays, and so serves both: it knows nothing of accounts and transactions, and depends on nothing that goes.
kept='//app/(tasks|terminal|remotestorage/core)[":]'

# git grep exits 1 for no match and 2 or more for an error, which fails the test (set -e) instead of passing it.
search() {
  local status=0
  git grep -nE "$1" -- "${@:2}" || status=$?
  if [ "$status" -gt 1 ]; then
    exit "$status"
  fi
}

new_build_files=(':(glob)core/**/BUILD.bazel' ':(glob)pages/**/BUILD.bazel' ':(glob)screens/**/BUILD.bazel' ':(glob)test/core/**/BUILD.bazel' 'tools/sample-db/BUILD.bazel')

# Comments explain, and directives (`# gazelle:`) end up as the deps that this reads anyway.
found=$(search '"//(test/)?app/' "${new_build_files[@]}")
found=$(grep -vE "$kept" <<< "$found" || true)
if [ -n "$found" ]; then
  echo "$found" >&2
  echo "The new app must not use the old one's code, which will be deleted: move what it needs into core/ or utils/." >&2
  bad=1
fi

found=$(search '"//(core|pages|screens)/' ':(glob)app/**/BUILD.bazel' ':(glob)test/app/**/BUILD.bazel')
if [ -n "$found" ]; then
  echo "$found" >&2
  echo "The old app must not use the new one's code: it has to stay as it is on main." >&2
  bad=1
fi

[ "$bad" -eq 0 ]
