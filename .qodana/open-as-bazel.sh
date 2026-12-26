#!/bin/sh
# The Bazel plugin opens a checkout as a Bazel project (bazel.project.auto.open.if.present, which the Qodana job sets)
# only when it has no .idea; with one, the IDE opens .idea as a plain project and Qodana analyses no modules. So the
# bootstrap moves .idea into .qodana (ignored by git, so a local run's .idea can be moved back).
set -e
if [ -d .idea ]; then
  rm -rf .qodana/idea
  mv .idea .qodana/idea
fi
# PR mode opens the base and head in the same container cache. Bazel enumerates source files
# during sync, so reusing the base revision's project model hides newly added Kotlin files.
# Drop the IDE's per-project state before each import and keep the shared indexes.
rm -rf /data/cache/idea/*/projects
# Manual targets are synced for the IDE's sake: `:<name>_ide_native` is what owns the native sources. It holds the
# module's commonMain files too, so with both synced every such file is in two modules, references are counted against
# one and declarations reported on the other (hundreds of false "unused" symbols). The scan leaves them out, and so
# doesn't analyse native-only sources.
sed -i 's/^allow_manual_targets_sync: true$/allow_manual_targets_sync: false/' .bazelproject
# The Android modules' model needs the SDK platform, which Bazel only downloads once its license is accepted.
sh bazel/ci/accept_android_license.sh

# The IDE's sync builds no jars, so the generated database code has to exist before it looks for it.
bazel build --keep_going $(bazel query 'filter("_sqldelight_jvm(_compiled)?$", //...)')
