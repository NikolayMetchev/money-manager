#!/usr/bin/env bash
# `bazel run //:format`: Gazelle writes every module's BUILD file (as `bazel run //:gazelle`), then ktlint -F
# formats the sources the `_ktlint` tests check. Build scripts,
# Bazel's own tools and generated or golden files are left alone.
set -euo pipefail
gazelle="$(pwd)/$1"
ktlint="$(pwd)/$2"
cd "$BUILD_WORKSPACE_DIRECTORY"
"$gazelle"

# Gazelle always writes LF, and it compares bytes, so in a checkout whose files are CRLF (core.autocrlf, Git for
# Windows' default) it rewrote every BUILD file. Give each one back the line ending Git checks it out with, so a
# run shows only the files Gazelle really changed. Elsewhere checkouts are LF and this does nothing.
autocrlf="$(git config --get core.autocrlf 2>/dev/null || true)"
git ls-files --eol --cached --others --exclude-standard -- 'BUILD.bazel' '*/BUILD.bazel' 2>/dev/null |
    while IFS=$'\t' read -r info file; do
        [[ -f "$file" ]] || continue
        case "$info" in
        *"attr/"*"eol=crlf"*) ;;
        *"attr/"*"eol=lf"* | *"attr/"*"-text"* | *"attr/"*"binary"*) continue ;;
        *) [[ "$autocrlf" == "true" ]] || continue ;;
        esac
        # awk, not `sed -i`: BSD sed (macOS) reads neither `-i` without a suffix nor `\r`.
        [[ "$info" == *"w/crlf"* ]] || {
            awk '{ sub(/\r+$/, ""); printf "%s\r\n", $0 }' "$file" > "$file.crlf" && mv "$file.crlf" "$file"
        }
    done

exec "$ktlint" -F "**/src/*/kotlin/**/*.kt" "!**/build/**" "!bazel-*/**" "!gradle/**" "!bazel/kmp/sqldelight/**" \
    "!bazel/kmp/constants/**" "!bazel/gazelle/**" "!bazel/kmp/resolver/**"
