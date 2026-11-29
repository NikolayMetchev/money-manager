"""`kmp_tar`: a release `.tar.gz` (the native `mm` assets, `mm-jvm`), written by //bazel/kmp/archive.

rules_pkg's pkg_tar did this before, but its tar writer is a py_binary, so every build carried Python, and with it Bazel's
C++ launcher maker: `--config=rbe` from Windows then needed a C toolchain for Linux just to analyse it.
"""

def _kmp_tar_impl(ctx):
    out = ctx.actions.declare_file(ctx.label.name + ".tar.gz")
    package = ctx.label.package + "/" if ctx.label.package else ""
    args = ctx.actions.args()
    args.add_all(["--format", "tar.gz", "--out", out, "--default_mode", ctx.attr.mode])
    files = []
    for target in ctx.attr.srcs + ctx.attr.renames.keys():
        executable = target[DefaultInfo].files_to_run.executable
        target_files = target[DefaultInfo].files.to_list()
        rename = ctx.attr.renames.get(target)
        if rename and len(target_files) != 1:
            fail("%s: a renamed target must be one file, got %d" % (target.label, len(target_files)))
        for f in target_files:
            if rename:
                entry = rename
            elif f.short_path.startswith(package):
                entry = f.short_path[len(package):]
            else:
                fail("%s is outside %s; rename it" % (f.short_path, ctx.label.package))
            args.add("%s=%s" % (entry, f.path))
            if f == executable:
                args.add_all(["--mode", entry + "=0755"])
            files.append(f)
    ctx.actions.run(
        executable = ctx.executable._tool,
        arguments = [args],
        inputs = files,
        outputs = [out],
        mnemonic = "KmpTar",
        progress_message = "Packing %{output}",
    )
    return [DefaultInfo(files = depset([out]))]

kmp_tar = rule(
    implementation = _kmp_tar_impl,
    doc = "`<name>.tar.gz`: each file of `srcs` at its path below this package, each of `renames` at its name, every " +
          "parent directory, a target's executable 0755 and the rest `mode`, all at 2000-01-01, as pkg_tar wrote them.",
    attrs = {
        "mode": attr.string(default = "0555", doc = "Every file's mode but an executable's (pkg_tar's default)."),
        "renames": attr.label_keyed_string_dict(allow_files = True, doc = "One-file target → its path in the archive."),
        "srcs": attr.label_list(allow_files = True, doc = "Files, each at its path below this package."),
        "_tool": attr.label(default = "//bazel/kmp/archive", executable = True, cfg = "exec"),
    },
)
