"""`kmp_launcher_test`: a native or browser test, run by the Kotlin/Native test launcher (`:launcher`)."""

def _platform_impl(settings, attr):
    # Without a `platform` the test stays on the build's own.
    if not attr.platform:
        return {"//command_line_option:platforms": settings["//command_line_option:platforms"]}
    return {"//command_line_option:platforms": [str(attr.platform)]}

_platform_transition = transition(
    implementation = _platform_impl,
    inputs = ["//command_line_option:platforms"],
    outputs = ["//command_line_option:platforms"],
)

def _impl(ctx):
    launcher = ctx.executable._launcher

    # The launcher is the test's own executable, named as Windows wants one (`.exe`); no wrapper script, so the
    # rule is the same on every OS. `args` (the test binary, or node and the test program) reach it as they are.
    exe = ctx.actions.declare_file(ctx.label.name + ("." + launcher.extension if launcher.extension == "exe" else ""))
    ctx.actions.symlink(output = exe, target_file = launcher, is_executable = True)
    runfiles = ctx.runfiles(files = ctx.files.data).merge(ctx.attr._launcher[DefaultInfo].default_runfiles)
    for target in ctx.attr.data:
        runfiles = runfiles.merge(target[DefaultInfo].default_runfiles)
    return [DefaultInfo(executable = exe, runfiles = runfiles)]

kmp_launcher_test = rule(
    implementation = _impl,
    doc = """Runs `args` through the test launcher, which turns their TeamCity output into `test.xml`.

    With a `platform` the test (its binary and launcher too) is built for that platform from whatever one the build
    targets, so one `bazel test` on Linux x64 links a linuxArm64 test binary and runs it on an arm64 executor
    (`exec_compatible_with`), and Bazel caches its result like any other test's.""",
    cfg = _platform_transition,
    attrs = {
        "platform": attr.label(doc = "The platform to build and run the test for, when not the build's own."),
        "data": attr.label_list(allow_files = True, doc = "The test binary or program, and what the tests read."),
        "_launcher": attr.label(
            default = Label("//bazel/kmp/testing/launcher"),
            executable = True,
            cfg = "target",
        ),
    },
    test = True,
)
