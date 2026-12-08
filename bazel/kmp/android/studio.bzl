"""`android_binary`: an `android_apk` as Android Studio's Bazel plugin (ASwB) launches one.

ASwB only runs and debugs targets whose rule class is `android_binary` (rules_android's). It builds the target with
`--output_groups=+android_deploy_info`, reads the one `*.deployinfo.pb` (rules_android's `AndroidDeployInfo` proto)
in that group, takes the launcher activity from the merged manifest it names, and installs the APKs it lists. Each
of those must be an output of the same build. This rule writes that proto for an APK `android_apk` already built,
so Studio installs the very APK `bazel build` makes; nothing is built twice.

The APK is built with Android on (`//bazel/kmp/platforms:android`), so the run configuration needs no
`--config=android`. Tag the target `manual`, or a plain `bazel build //...` builds Android through it.
"""

load("//bazel/kmp/android:apk.bzl", "AndroidAppInfo")

def _android_on_impl(_settings, _attr):
    return {"//bazel/kmp/platforms:android": True}

_android_on = transition(
    implementation = _android_on_impl,
    inputs = [],
    outputs = ["//bazel/kmp/platforms:android"],
)

# Every one-byte value but 0x7f, as Starlark has no chr() nor \x escapes, and rejects \177.
_BYTE = (
    "\000\001\002\003\004\005\006\007\010\011\012\013\014\015\016\017\020\021\022\023\024\025\026\027" +
    "\030\031\032\033\034\035\036\037 !\"#$%&'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]" +
    "^_`abcdefghijklmnopqrstuvwxyz{|}~"
)

def _field(number, value):
    """A length-delimited protobuf field. Starlark can't write bytes over 0x7f, so lengths stay under 127."""
    if len(value) > 126:
        fail("deploy info path too long for a one-byte length (%d): %s" % (len(value), value))
    return _BYTE[number << 3 | 2] + _BYTE[len(value)] + value

def _artifact(file):
    # Artifact { string exec_root_path = 1; }
    return _field(1, file.path)

def _android_binary_impl(ctx):
    app = ctx.attr.apk[0][AndroidAppInfo]
    apks = ctx.attr.apk[0][DefaultInfo].files.to_list()
    manifest = app.merged_manifest

    # AndroidDeployInfo { Artifact merged_manifest = 1; repeated Artifact apks_to_deploy = 3; }
    deploy_info = ctx.actions.declare_file(ctx.label.name + ".deployinfo.pb")
    ctx.actions.write(
        deploy_info,
        _field(1, _artifact(manifest)) + "".join([_field(3, _artifact(apk)) for apk in apks]),
    )
    return [
        DefaultInfo(files = depset(apks)),
        OutputGroupInfo(android_deploy_info = depset([deploy_info, manifest] + apks)),
    ]

android_binary = rule(
    implementation = _android_binary_impl,
    attrs = {
        "apk": attr.label(
            mandatory = True,
            providers = [AndroidAppInfo],
            cfg = _android_on,
            doc = "The `android_apk` to launch.",
        ),
        "_allowlist_function_transition": attr.label(
            default = "@bazel_tools//tools/allowlists/function_transition_allowlist",
        ),
    },
    doc = "An `android_apk` as Android Studio launches it (module docstring).",
)
