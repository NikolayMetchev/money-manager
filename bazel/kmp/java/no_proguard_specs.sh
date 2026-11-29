#!/usr/bin/env bash
# The Java toolchain's proguard_allowlister (BUILD.bazel): nothing here sets java_library's `proguard_specs`.
echo "proguard_specs aren't supported: R8 takes its keep rules itself (//bazel/kmp/r8)" >&2
exit 1
