#!/usr/bin/env bash
# Writes the netrc file Bazel reads (`NETRC`) with a login for GitHub Packages, which refuses an anonymous read even of a
# public package: the Mappie build for Kotlin 2.5.0 is published there (MODULE.bazel's maven_kmp repositories). Prints
# the file's path. A token without `packages: read` leaves the file in place and the download fails with a 401.
#
# Usage: bazel/ci/github_packages_netrc.sh   (GITHUB_PACKAGES_TOKEN holds the token)
set -euo pipefail
: "${GITHUB_PACKAGES_TOKEN:?set GITHUB_PACKAGES_TOKEN to a token that can read packages}"
file="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/github-packages.netrc"
(umask 077 && printf 'machine maven.pkg.github.com\n  login token\n  password %s\n' "$GITHUB_PACKAGES_TOKEN" > "$file")
echo "$file"
