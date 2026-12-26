#!/usr/bin/env bash
# One coverage report (Kover's XML, which is JaCoCo's format) from the JVM and Android host tests, run first with `--config=coverage`, which leaves each test's
# binary report (coverage.ic, from the IntelliJ coverage engine) in its test.outputs. It counts the production
# modules' classes (each module's _jvm and _android jars, without SQLDelight's generated code), and credits a line to
# every test that ran it, not only its own module's.
#
# ANDROID=false leaves the Android host tests and jars out (a pull request that skips Android has not run them).
#
# Usage: bazel/kmp/testing/coverage.sh <xml-file> [bazel flags, such as --config=rbe]
set -euo pipefail
cd "$(dirname "$0")/../../.."

out=$(realpath -m "$1")
shift
platforms='jvm|android'
[ "${ANDROID:-true}" = true ] || platforms='jvm'
flags=("$@" --config=coverage)

testlogs=$(bazel info "${flags[@]}" bazel-testlogs)
reports=()
# Each test with its shard_count (0 if unsharded): a sharded test leaves a report per shard, and the testlogs can keep
# the reports of an earlier, differently sharded run.
tests=$(bazel query "${flags[@]}" "attr(name, '^test_($platforms)\$', tests(//...))" --output=xml |
  awk -F'"' '/<rule /{ for (i = 1; i < NF; i++) if ($i == " name=") label = $(i + 1); shards[label] += 0 }
    /<int name="shard_count"/ { shards[label] = $4 }
    END { for (label in shards) print label, shards[label] }' | sort)
while read -r test shards; do
  dir="$testlogs/$(tr : / <<<"${test#//}")"
  outputs=("$dir/test.outputs")
  if [ "$shards" -gt 1 ]; then
    outputs=()
    for ((shard = 1; shard <= shards; shard++)); do outputs+=("$dir/shard_${shard}_of_$shards/test.outputs"); done
  fi
  for output in "${outputs[@]}"; do
    if [ ! -f "$output/coverage.ic" ]; then
      echo "$test has no coverage report in $output: run it with --config=coverage first" >&2
      exit 1
    fi
    reports+=("$output/coverage.ic")
  done
done <<<"$tests"

libs="attr(name, '_($platforms)\$', kind('kt_jvm_library', //app/... + //core/... + //pages/... + //screens/... + //utils/... + //tools/...))
  except attr(name, '_sqldelight_', //...)"
bazel build "${flags[@]}" -- $(bazel query "${flags[@]}" "$libs")
# A class both platforms compile reports the JVM jar's bytecode, which is what the JVM tests ran: the reporter keeps
# the first root that has a class, and the Android build's lambdas can be numbered differently.
classfiles=()
for jar in $(bazel cquery "${flags[@]}" "$libs" --output=files | grep '\.jar$' | grep -v -- '-sources\.jar$' |
  sort -t_ -k1,1 | awk '/_jvm\.jar$/ { print; next } { android[++n] = $0 } END { for (i = 1; i <= n; i++) print android[i] }'); do
  classfiles+=(--classfiles "$PWD/$jar")
done

# The XML names files by package, and Codecov maps them onto the repository's paths. Only the HTML report reads
# sources, but the reporter wants a source root.
bazel run "${flags[@]}" //bazel/kmp/testing:kover_cli -- report "${reports[@]}" "${classfiles[@]}" \
  --src "$PWD/app" --src "$PWD/core" --src "$PWD/pages" --src "$PWD/screens" --xml "$out"
