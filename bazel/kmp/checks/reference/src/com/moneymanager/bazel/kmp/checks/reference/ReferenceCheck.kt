// Fails when a Kotlin source names what its module must not (kmp_reference_check, #1014). Comment lines (`//`,
// `/*`, `*`) may name it in prose.
package com.moneymanager.bazel.kmp.checks.reference

import java.io.File
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val options = mutableMapOf<String, String>()
    val paths = mutableListOf<String>()
    var i = 0
    while (i < args.size) {
        if (args[i].startsWith("--") && i + 1 < args.size) {
            options[args[i].removePrefix("--")] = args[i + 1]
            i += 2
        } else {
            paths += args[i++]
        }
    }
    val pattern = options["regex"].orEmpty()
    val regex =
        try {
            Regex(pattern)
        } catch (e: IllegalArgumentException) {
            System.err.println(e.message)
            exitProcess(2)
        }
    val strip = options["strip"].orEmpty()
    val offenders = paths.flatMap { path -> scan(File(path), regex).map { path.removePrefix(strip) + ":" + it } }
    if (offenders.isNotEmpty()) {
        System.err.println("${options["module"]} must not match $pattern: ${options["reason"]}\nOffending references:")
        offenders.forEach { System.err.println("  $it") }
        exitProcess(1)
    }
    File(requireNotNull(options["out"]) { "--out is required" }).writeBytes(ByteArray(0))
}

/** `line  text` for each line of [file] that isn't a comment and matches [regex]. */
internal fun scan(
    file: File,
    regex: Regex,
): List<String> =
    file.readLines().mapIndexedNotNull { index, raw ->
        val line = raw.trim()
        val comment = line.startsWith("*") || line.startsWith("//") || line.startsWith("/*")
        if (!comment && regex.containsMatchIn(line)) "${index + 1}  $line" else null
    }
