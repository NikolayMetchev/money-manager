package com.moneymanager.bazel.kmp.android

import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Runs Android lint over an `android_lint` model, as AGP's `lint<Variant>` does.
 *
 * Arguments: the model's files, `--`, then lint's own flags. The model names its paths against `@ROOT@` (the runfiles'
 * workspace directory), `@TMP@` and `@SEP@`; this writes a copy with them filled in, and points lint's cache, partial
 * results and Android user home at the test's temporary directory.
 */
fun main(args: Array<String>) {
    val root = Path.of("").toAbsolutePath()
    val tmp = Path.of(System.getenv("TEST_TMPDIR") ?: System.getProperty("java.io.tmpdir")).toAbsolutePath()
    val model = tmp.resolve("lint-model")
    Files.createDirectories(model)
    val separator = args.indexOf("--").let { if (it < 0) args.size else it }
    var sdkHome: String? = null
    for (arg in args.copyOfRange(0, separator)) {
        val file = Path.of(arg)
        val content = fill(Files.readString(file), root, tmp)
        if (file.fileName.toString() == "sdk-home") {
            sdkHome = content.trim()
        } else {
            Files.writeString(model.resolve(file.fileName), content)
        }
    }
    System.setProperty("user.home", tmp.toString())
    System.setProperty("ANDROID_USER_HOME", tmp.resolve("android").toString())
    val lint =
        mutableListOf(
            "--lint-model",
            model.toString(),
            "--cache-dir",
            tmp.resolve("lint-cache").toString(),
            "--text",
            "stdout",
        )
    if (sdkHome != null) {
        lint += listOf("--sdk-home", sdkHome)
    }
    System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")?.let {
        lint += listOf("--xml", Path.of(it, "lint-results.xml").toString())
    }
    lint += args.copyOfRange(minOf(separator + 1, args.size), args.size)
    Class
        .forName("com.android.tools.lint.Main")
        .getMethod("main", Array<String>::class.java)
        .invoke(null, lint.toTypedArray())
}

private fun fill(
    text: String,
    root: Path,
    tmp: Path,
): String =
    text
        .replace("@ROOT@", slashes(root))
        .replace("@TMP@", slashes(tmp))
        .replace("@SEP@", File.pathSeparator)

private fun slashes(path: Path): String = path.toString().replace('\\', '/')
