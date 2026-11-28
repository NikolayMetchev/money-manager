// Writes a module's Java resources into a jar (kmp_resource_jar, //bazel/kmp:resources.bzl).
//
// Each argument is `entry=file`. A later argument for the same entry wins, as a KMP compilation's leaf source set's
// resources win over commonMain's. Entries are written sorted, with a fixed time, so the jar is the same on every
// machine.
package com.moneymanager.bazel.kmp.resources

import java.io.File
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.system.exitProcess

// The fixed time Bazel's own jars carry. Set as local DOS time, never through a time zone, so every machine writes
// the same bytes.
private val STAMP: LocalDateTime = LocalDateTime.of(2010, 1, 1, 0, 0)

fun main(args: Array<String>) {
    try {
        require(args.size >= 2 && args[0] == "--out") { "usage: --out <jar> entry=file…" }
        write(File(args[1]), args.drop(2))
    } catch (e: Exception) {
        System.err.println("kmp_resource_jar: ${e.message}")
        exitProcess(1)
    }
}

internal fun entries(args: List<String>): Map<String, String> =
    args.associate { arg ->
        val entry = arg.substringBefore('=', "")
        val file = arg.substringAfter('=', "")
        require(entry.isNotEmpty() && file.isNotEmpty()) { "want entry=file, got \"$arg\"" }
        entry to file
    }

private fun write(
    out: File,
    args: List<String>,
) {
    val files = entries(args)
    ZipOutputStream(out.outputStream().buffered()).use { zip ->
        for (name in files.keys.sorted()) {
            zip.putNextEntry(ZipEntry(name).apply { setTimeLocal(STAMP) })
            File(files.getValue(name)).inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
}
