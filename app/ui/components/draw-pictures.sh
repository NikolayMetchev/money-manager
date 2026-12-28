#!/usr/bin/env bash
# Draws the parts' pictures again (docs/v2/design/ui/look.md). Look at what changed before committing it.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
kept=app/ui/components/src/jvmTest/resources/pictures
# The test fails while a picture differs, and leaves what it drew in its outputs.
bazel test --config=rbe --remote_download_outputs=all --nocache_test_results //app/ui/components:test_jvm || true
drawn=bazel-testlogs/app/ui/components/test_jvm/test.outputs
if compgen -G "$drawn/*.png" > /dev/null; then
    cp "$drawn"/*.png "$kept"/
fi
