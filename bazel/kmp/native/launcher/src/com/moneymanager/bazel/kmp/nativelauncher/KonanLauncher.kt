package com.moneymanager.bazel.kmp.nativelauncher

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

private const val INCLUDE = "-Xinclude="

private const val ADD_CACHE = "-Xadd-cache="

private const val TEMP = "{temp}"

private const val LIBRARY_PATH = "-libraryPath"

private const val STATIC_LIBRARY = "-staticLibrary"

/**
 * The tools that aren't konan's: konan's jar carries the common metadata compiler (Gradle's
 * `compileCommonMainKotlinMetadata`) and the Kotlin/JS and Kotlin/Wasm compilers too, so they run with the same
 * compiler plugins.
 */
private val COMPILERS =
    mapOf(
        "kotlinc-metadata" to "org.jetbrains.kotlin.cli.metadata.KotlinMetadataCompiler",
        "kotlinc-js" to "org.jetbrains.kotlin.cli.js.K2JSCompiler",
        "kotlinc-wasm" to "org.jetbrains.kotlin.cli.js.KotlinWasmCompiler",
    )

/**
 * Starts a konan tool for `run_konan`, in front of konan's own `MainKt`.
 *
 * Bazel passes execroot-relative paths, and konan resolves most of them fine, but it matches `-Xinclude` and
 * `-Xadd-cache` against the libraries it resolved by absolute path, so a relative one is never found. Actions have no
 * shell to make it absolute, so this does.
 *
 * It also replaces `{temp}` in any argument with a directory of its own, deleted afterwards, the way rules_kotlin does
 * for JVM plugin options: a plugin that keeps state between compiles (Mappie) then never reads an earlier build's.
 *
 * cinterop copies each `-staticLibrary` into a temporary klib directory and deletes it afterwards. On Windows the copy
 * keeps the read-only attribute Bazel gives its outputs, so the delete fails; cinterop gets a writable copy of each
 * library instead.
 *
 * `run_konan` passes the tool's arguments in params files (`@file`, one argument per line), as a module's command line
 * can pass Windows' 32767-character limit; this reads them back.
 *
 * It runs on konan's classpath, so it uses konan's own Kotlin stdlib (the toolchain's Kotlin version, as konan is
 * pinned to it): only its own jar joins that classpath (toolchain.bzl's `_launch`).
 */
fun main(commandLine: Array<String>) {
    val args = expandParamsFiles(commandLine)
    var temp: Path? = null
    fun tempDir(): Path = temp ?: Files.createTempDirectory("konan").also { temp = it }
    for (i in args.indices) {
        for (option in listOf(INCLUDE, ADD_CACHE)) {
            if (args[i].startsWith(option)) {
                args[i] = option + Path.of(args[i].substring(option.length)).toAbsolutePath()
            }
        }
        if (args[i].contains(TEMP)) {
            args[i] = args[i].replace(TEMP, tempDir().toString())
        }
        if (args[i] == STATIC_LIBRARY && i >= 2 && i + 1 < args.size && args[i - 2] == LIBRARY_PATH) {
            val dir = Files.createDirectories(tempDir().resolve("static$i"))
            val copy = Files.copy(Path.of(args[i - 1], args[i + 1]), dir.resolve(args[i + 1]))
            if (!copy.toFile().setWritable(true)) {
                throw IOException("can't make $copy writable")
            }
            args[i - 1] = dir.toString()
        }
    }
    var exitCode = 0
    try {
        val compiler = args.firstOrNull()?.let(COMPILERS::get)
        if (compiler != null) {
            exitCode = compile(compiler, args.copyOfRange(1, args.size))
        } else {
            Class
                .forName("org.jetbrains.kotlin.cli.utilities.MainKt")
                .getMethod("main", Array<String>::class.java)
                .invoke(null, args)
        }
    } finally {
        temp?.toFile()?.walkBottomUp()?.forEach(::deleteBestEffort)
    }
    if (exitCode != 0) {
        exitProcess(exitCode)
    }
}

private fun expandParamsFiles(args: Array<String>): Array<String> =
    args
        .flatMap { if (it.startsWith("@")) Files.readAllLines(Path.of(it.substring(1))) else listOf(it) }
        .toTypedArray()

private fun compile(
    compilerClass: String,
    args: Array<String>,
): Int {
    val cliCompiler = Class.forName("org.jetbrains.kotlin.cli.common.CLICompiler")
    val compiler = Class.forName(compilerClass).getConstructor().newInstance()
    val doMainNoExit = cliCompiler.getMethod("doMainNoExit", cliCompiler, Array<String>::class.java)
    val exitCode = doMainNoExit.invoke(null, compiler, args)
    return exitCode.javaClass.getMethod("getCode").invoke(exitCode) as Int
}

// The compile already succeeded, so a temp file left behind (Windows keeps read-only ones) only warns.
private fun deleteBestEffort(file: File) {
    if (!file.delete() && !(file.setWritable(true) && file.delete())) {
        System.err.println("warning: couldn't delete $file")
    }
}
