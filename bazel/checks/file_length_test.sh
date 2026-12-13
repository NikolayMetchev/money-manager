#!/usr/bin/env bash
# Fails when a Kotlin file passes the line limit CLAUDE.md sets (#1758): split it along its seams.
# $1 is a file at the repository's root: the test runs unsandboxed (see BUILD.bazel), so its runfiles link to the tree.
set -euo pipefail
root=$(dirname "$(readlink -f "$1")")
cd "$root"
limit=1000
bad=0

# Into a variable first, so that a git that fails fails the test (set -e) instead of passing it with nothing to check.
files=$(git -c core.quotePath=false ls-files '*.kt' '*.kts')
while IFS= read -r file; do
  # A file deleted in the working tree is still listed until the deletion is staged.
  [ -f "$file" ] || continue
  lines=$(wc -l < "$file")
  if [ "$lines" -gt "$limit" ]; then
    echo "$file: $lines lines" >&2
    bad=1
  fi
done <<< "$files"

if [ "$bad" -ne 0 ]; then
  echo "The files above pass $limit lines: split each into cohesive files, one concept each." >&2
  exit 1
fi
