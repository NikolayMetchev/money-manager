#!/usr/bin/env bash
# Downloads what a BuildBuddy remote run uploaded from $BUILDBUDDY_ARTIFACTS_DIRECTORY (build_and_test.sh's outputs)
# into a directory, at the paths the run gave them, through BuildBuddy's API (GetInvocation, GetFile), all at once.
# SKIP (an extended regex) leaves out the artifacts whose names match it, and <directory>/artifacts.txt lists every
# artifact's name and URI, the skipped ones too: Build and Test skips the native test binaries and hands each Native
# Tests job its own target's URI, which `--file` downloads alone (with curl only: no jq on that runner).
#
# Usage: BUILDBUDDY_API_KEY=… [SKIP=…] bazel/ci/fetch_artifacts.sh <invocation id> <directory>
#        BUILDBUDDY_API_KEY=… bazel/ci/fetch_artifacts.sh --file <uri> <file>
set -euo pipefail
api=https://app.buildbuddy.io/api/v1
call() {
  curl -fsS --retry 3 -X POST "$api/$1" -H "x-buildbuddy-api-key: $BUILDBUDDY_API_KEY" \
    -H 'Content-Type: application/json' -d "$2" "${@:3}"
}

if [ "$1" = --file ]; then
  mkdir -p "$(dirname "$3")"
  call GetFile "{\"uri\": \"$2\"}" -o "$3"
  exit
fi

invocation=$1
dir=$2
mkdir -p "$dir"
call GetInvocation "{\"selector\": {\"invocation_id\": \"$invocation\"}, \"include_artifacts\": true}" |
  jq -r '.invocation[0] // error("invocation not found") | (.artifacts // [])[] | "\(.name) \(.uri)"' > "$dir/artifacts.txt"
pids=()
while read -r name uri; do
  if [ -n "${SKIP:-}" ] && [[ $name =~ $SKIP ]]; then continue; fi
  mkdir -p "$(dirname "$dir/$name")"
  { call GetFile "{\"uri\": \"$uri\"}" -o "$dir/$name" && echo "$name"; } &
  pids+=("$!")
done < "$dir/artifacts.txt"
status=0
for pid in "${pids[@]}"; do wait "$pid" || status=1; done
exit "$status"
