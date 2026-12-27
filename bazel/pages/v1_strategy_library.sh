#!/usr/bin/env bash
# Writes the strategy library that released v1 apps fetch from <pages-url>/strategy-library/ to <out>. Its built-in
# strategies are Kotlin of the old app, which is gone from this branch, so it is built from the newest v1 release tag,
# whose build still renders it.
#
# Usage: bazel/pages/v1_strategy_library.sh <out directory>
set -euo pipefail
out=$(mkdir -p "$1" && cd "$1" && pwd)
tag=$(git ls-remote --tags --refs origin 'refs/tags/v1.*' | sed 's|.*refs/tags/||' | sort -V | tail -n 1)
[ -n "$tag" ] || { echo "no v1 release tag on origin" >&2; exit 1; }
echo "Building the v1 strategy library from $tag"
git fetch -q --depth=1 origin "refs/tags/$tag"
work=$(mktemp -d)/v1
git worktree add -q --detach "$work" FETCH_HEAD
trap 'git worktree remove --force "$work" 2>/dev/null || true' EXIT
# A user.bazelrc holds the developer's own settings, such as remote execution.
if [ -f user.bazelrc ]; then cp user.bazelrc "$work/"; fi
(cd "$work" && bazel build --remote_download_outputs=toplevel //tools/strategy-catalog:catalog_site)
rm -rf "$out"
cp -RL "$work/bazel-bin/tools/strategy-catalog/catalog_site/strategy-library" "$out"
chmod -R u+w "$out"
[ -s "$out/index.json" ] || { echo "no index.json in the library built from $tag" >&2; exit 1; }
