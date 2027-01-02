"""ktlint and detekt as tests (#1015): what Gradle's `check` runs through the ktlint and detekt plugins.

Each module's hand-written sources get `:<name>_ktlint` and `:<name>_detekt`, the tool's own `main` run as a
java_test, so a finding fails `bazel test` with the tool's report and nothing needs a shell. Generated sources
are left out, as the Gradle plugins' filters do. ktlint reads the tree's `.editorconfig` files (a module's
own and those above it), so it applies `ktlint_official` with their overrides, as ktlint-gradle does. detekt
reads the root `detekt.yml` over its defaults. The full JVM check uses the target's compile classpath.
Other source sets use light analysis.
"""

load("@rules_java//java:java_test.bzl", "java_test")
load("@rules_java//java/common:java_info.bzl", "JavaInfo")
load("//bazel/kmp:optional.bzl", "JVM_ONLY")

_KTLINT = Label("@ktlint_cli//:io_github_ktlint_core_ktlint_cli")
_DETEKT = Label("@detekt_cli//:dev_detekt_detekt_cli")
_DETEKT_CONFIG = Label("//:detekt.yml")
_EDITORCONFIGS = Label("//:editorconfigs")

def _argfile_impl(ctx):
    jars = []
    paths = [f.short_path for f in ctx.files.srcs]
    if ctx.attr.tool == "ktlint":
        lines = paths
    else:
        # One --input per path: detekt splits a single one on File.pathSeparatorChar, which is `;` on Windows.
        lines = [arg for path in paths for arg in ["--input", path]]
        lines += ["--config", ctx.file.config.short_path, "--build-upon-default-config"]
        if ctx.attr.compile_target:
            jars = ctx.attr.compile_target[JavaInfo].transitive_compile_time_jars.to_list()
            if ctx.attr.associate:
                # ABI jars leave out internal declarations, which a test sees in the module it tests: it gets that one's full jar.
                full = {output.compile_jar: output.class_jar for output in ctx.attr.associate[JavaInfo].java_outputs}
                jars = depset([full.get(jar, jar) for jar in jars]).to_list()
            separator = ";" if ctx.target_platform_has_constraint(ctx.attr._windows[platform_common.ConstraintValueInfo]) else ":"
            # Detekt alpha.7 embeds Kotlin 2.4, which accepts JVM targets up to 26.
            lines += ["--analysis-mode=full", "--jvm-target", "26", "--classpath", separator.join([jar.short_path for jar in jars]), "--", "-Xmulti-platform"]
    out = ctx.actions.declare_file(ctx.label.name + ".args")
    ctx.actions.write(out, "\n".join(lines) + "\n")
    return [DefaultInfo(files = depset([out]), runfiles = ctx.runfiles(files = jars))]

# The tools' command lines go in an argument file (`@file`, which clikt and JCommander both read), as a module's
# sources can pass Windows' command-line limit.
_argfile = rule(
    implementation = _argfile_impl,
    attrs = {
        "associate": attr.label(providers = [JavaInfo]),
        "compile_target": attr.label(providers = [JavaInfo]),
        "_windows": attr.label(default = "@platforms//os:windows"),
        "config": attr.label(allow_single_file = True),
        "srcs": attr.label_list(allow_files = [".kt"]),
        "tool": attr.string(values = ["ktlint", "detekt"]),
    },
)

def _lint_test(name, tool, srcs, main_class, runtime_dep, config = None, data = [], only = [], compile_target = None, associate = None):
    _argfile(name = name + "_args", srcs = srcs, tool = tool, config = config, compile_target = compile_target, associate = associate, testonly = True, target_compatible_with = only)
    java_test(
        name = name,
        size = "medium" if compile_target else "small",
        main_class = main_class,
        use_testrunner = False,
        args = ["@$(rootpath :%s_args)" % name],
        data = [":%s_args" % name] + srcs + ([config] if config else []) + data,
        runtime_deps = [runtime_dep],
        target_compatible_with = only,
    )

def kmp_lint(name, srcs, only = [], jvm_srcs = [], jvm_target = None, associate = None):
    """`:<name>_ktlint` and `:<name>_detekt` over srcs, the module's hand-written `.kt` files.

    Args:
        name: the kmp_library or kmp_test the sources belong to.
        srcs: its hand-written sources, every source set's.
        only: `target_compatible_with` of both tests (a module no JVM builds is its platform's alone).
        jvm_srcs: sources compiled for the JVM.
        jvm_target: the Kotlin JVM library that supplies the analysis classpath.
        associate: the Kotlin JVM library whose internal declarations jvm_srcs see (a test's module).
    """
    if not srcs:
        return
    # ktlint reads every .editorconfig above a file (app/terminal's lets Mosaic composables be PascalCase).
    editorconfigs = native.glob([".editorconfig"], allow_empty = True) + [_EDITORCONFIGS]
    _lint_test(name + "_ktlint", "ktlint", srcs, "io.github.ktlint.core.Main", _KTLINT, data = editorconfigs, only = only)
    if not jvm_srcs or not jvm_target:
        _lint_test(name + "_detekt", "detekt", srcs, "dev.detekt.cli.Main", _DETEKT, config = _DETEKT_CONFIG, only = only)
        return

    full_config = Label("//bazel/kmp/lint:full_jvm_analysis")
    remaining_srcs = [src for src in srcs if src not in jvm_srcs]
    light_only = only if remaining_srcs else only + select({
        full_config: ["@platforms//:incompatible"],
        "//conditions:default": [],
    })
    _lint_test(
        name + "_detekt",
        "detekt",
        select({full_config: remaining_srcs, "//conditions:default": srcs}),
        "dev.detekt.cli.Main",
        _DETEKT,
        config = _DETEKT_CONFIG,
        only = light_only,
    )
    _lint_test(
        name + "_detekt_full",
        "detekt",
        jvm_srcs,
        "dev.detekt.cli.Main",
        _DETEKT,
        config = _DETEKT_CONFIG,
        only = JVM_ONLY + select({full_config: [], "//conditions:default": ["@platforms//:incompatible"]}),
        compile_target = jvm_target,
        associate = associate,
    )
