#!/usr/bin/env bash
# Fails for a query under app/db that no main source calls (#2118): dead ones are deleted, and ones only tests make
# live in test/app/db/read, so that a test reads what the app reads wherever it can.
# $1 is a file at the repository's root: the test runs unsandboxed (see BUILD.bazel), so its runfiles link to the tree.
set -euo pipefail
export LC_ALL=C
root=$(dirname "$(readlink -f "$1")")
cd "$root"

# Every name that a main Kotlin source calls or takes a reference to. Comment lines don't count.
called=$(git grep -hIE '[A-Za-z0-9_][[:space:]]*\(|::' -- 'app/*.kt' 'tools/*.kt' 'utils/*.kt' ':!*Test/*' |
  grep -vE '^[[:space:]]*(//|/?\*|import )' |
  grep -oE '[A-Za-z_][A-Za-z0-9_]*[[:space:]]*\(|::[A-Za-z_][A-Za-z0-9_]*' |
  tr -d ':( \t' | sort -u)

# Every query, as "name file". One already gone from the tree but not yet from the index is skipped.
queries=$(git grep -IE '^[A-Za-z_][A-Za-z0-9_]*:' -- 'app/db/*.sq' | awk -F: '{print $2, $1}' | sort)

uncalled=$(join -v 1 <(echo "$queries") <(echo "$called"))
if [ -n "$uncalled" ]; then
  echo "No main source calls these queries: delete them, or move those that only tests make to test/app/db/read." >&2
  echo "$uncalled" >&2
  exit 1
fi
