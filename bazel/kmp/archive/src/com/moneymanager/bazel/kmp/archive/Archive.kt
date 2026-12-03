// Writes an archive the same on every machine: a module's Java resources as a jar (kmp_resource_jar,
// //bazel/kmp:resources.bzl) or a release `.tar.gz` (kmp_tar, //bazel/kmp:tar.bzl).
//
// Each argument is `entry=file`. A later argument for the same entry wins, as a KMP compilation's leaf source set's
// resources win over commonMain's. Entries are written sorted, with a fixed time; a tar also gets every parent
// directory, `--mode entry=0755` per file and `--default_mode` for the rest, as rules_pkg's pkg_tar wrote them.
package com.moneymanager.bazel.kmp.archive

import java.io.File
import java.io.OutputStream
import java.time.LocalDateTime
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.system.exitProcess

// The fixed time Bazel's own jars carry. Set as local DOS time, never through a time zone, so every machine writes
// the same bytes.
private val ZIP_STAMP: LocalDateTime = LocalDateTime.of(2010, 1, 1, 0, 0)

// 2000-01-01T00:00:00Z, the time rules_pkg gave every tar entry.
internal const val TAR_MTIME = 946_684_800L

private const val BLOCK = 512

// Python's tarfile (rules_pkg's writer) pads an archive to whole 20-block records, as tar(1) does.
private const val RECORD = BLOCK * 20

private const val DIRECTORY_MODE = "0755"

internal class Options(
    val format: String,
    val out: File,
    val defaultMode: String,
    val modes: Map<String, String>,
    val entries: Map<String, String>,
)

internal fun parse(args: List<String>): Options {
    var format = "zip"
    var out: String? = null
    var defaultMode = "0644"
    val modes = mutableMapOf<String, String>()
    val entries = mutableListOf<String>()
    var i = 0
    while (i < args.size) {
        val arg = args[i]
        // No flag has an `=`, so `--x=y` is an entry, whatever its name starts with.
        if (!arg.startsWith("--") || '=' in arg) {
            entries += arg
            i++
            continue
        }
        require(i + 1 < args.size) { "$arg needs a value" }
        val value = args[i + 1]
        when (arg) {
            "--format" -> format = value
            "--out" -> out = value
            "--default_mode" -> defaultMode = value
            "--mode" -> modes += pair(value, "entry=mode")
            else -> throw IllegalArgumentException("unknown flag $arg")
        }
        i += 2
    }
    require(format == "zip" || format == "tar.gz") { "--format is zip or tar.gz, got \"$format\"" }
    return Options(format, File(requireNotNull(out) { "--out is required" }), defaultMode, modes, entries(entries))
}

private fun pair(
    arg: String,
    want: String,
): Pair<String, String> {
    val key = arg.substringBefore('=', "")
    val value = arg.substringAfter('=', "")
    require(key.isNotEmpty() && value.isNotEmpty()) { "want $want, got \"$arg\"" }
    return key to value
}

internal fun entries(args: List<String>): Map<String, String> = args.associate { pair(it, "entry=file") }

fun main(args: Array<String>) {
    try {
        val options = parse(args.toList())
        options.out.outputStream().buffered().use { out ->
            if (options.format == "zip") {
                writeZip(out, options.entries)
            } else {
                writeTarGz(out, options.entries, options.modes, options.defaultMode)
            }
        }
    } catch (e: Exception) {
        System.err.println("archive: ${e.message}")
        exitProcess(1)
    }
}

private fun writeZip(
    out: OutputStream,
    files: Map<String, String>,
) {
    ZipOutputStream(out).use { zip ->
        for (name in files.keys.sorted()) {
            zip.putNextEntry(ZipEntry(name).apply { setTimeLocal(ZIP_STAMP) })
            File(files.getValue(name)).inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
}

internal fun writeTarGz(
    out: OutputStream,
    files: Map<String, String>,
    modes: Map<String, String>,
    defaultMode: String,
) {
    val unknown = modes.keys - files.keys
    require(unknown.isEmpty()) { "--mode for no entry: ${unknown.sorted()}" }
    val directories = files.keys.flatMap(::parents).toSet()
    val gzip = GZIPOutputStream(out)
    var written = 0L
    // A directory sorts before what's in it: `a/` is a prefix of `a/b`.
    for (name in (directories.map { "$it/" } + files.keys).sorted()) {
        if (name.endsWith("/")) {
            gzip.write(header(name, DIRECTORY_MODE, size = 0, directory = true))
            written += BLOCK
            continue
        }
        val file = File(files.getValue(name))
        val size = file.length()
        gzip.write(header(name, modes[name] ?: defaultMode, size, directory = false))
        file.inputStream().use { it.copyTo(gzip) }
        val padding = (BLOCK - size % BLOCK) % BLOCK
        gzip.write(ByteArray(padding.toInt()))
        written += BLOCK + size + padding
    }
    // Two zero blocks end the archive; then zeros to the record.
    written += 2 * BLOCK
    gzip.write(ByteArray(2 * BLOCK + ((RECORD - written % RECORD) % RECORD).toInt()))
    gzip.finish()
}

private fun parents(path: String): List<String> {
    val parts = path.split('/').dropLast(1)
    return parts.indices.map { parts.subList(0, it + 1).joinToString("/") }
}

// A ustar header. Names over 100 bytes are split into the prefix field at a `/`.
private fun header(
    path: String,
    mode: String,
    size: Long,
    directory: Boolean,
): ByteArray {
    val header = ByteArray(BLOCK)
    val [prefix, name] = split(path)
    put(header, 0, 100, name.toByteArray())
    put(header, 100, 8, octal(mode.toLong(8), 7))
    put(header, 108, 8, octal(0, 7))
    put(header, 116, 8, octal(0, 7))
    put(header, 124, 12, octal(size, 11))
    put(header, 136, 12, octal(TAR_MTIME, 11))
    header[156] = if (directory) '5'.code.toByte() else '0'.code.toByte()
    put(header, 257, 6, "ustar\u0000".toByteArray())
    put(header, 263, 2, "00".toByteArray())
    put(header, 345, 155, prefix.toByteArray())
    // The checksum is taken with its own field as spaces.
    put(header, 148, 8, "        ".toByteArray())
    val checksum = header.sumOf { it.toInt() and 0xFF }
    // Six digits, a NUL and a space.
    put(header, 148, 8, octal(checksum.toLong(), 6) + byteArrayOf(' '.code.toByte()))
    return header
}

// The fields hold bytes, so a name in a multi-byte script is measured as UTF-8: the longest prefix that fits wins.
internal fun split(path: String): Pair<String, String> {
    if (path.toByteArray().size <= 100) return "" to path
    return path.indices
        .reversed()
        .filter { path[it] == '/' && it > 0 }
        .map { path.substring(0, it) to path.substring(it + 1) }
        .firstOrNull { [prefix, name] -> prefix.toByteArray().size <= 155 && name.toByteArray().size <= 100 }
        ?: throw IllegalArgumentException("$path is too long for a tar")
}

private fun octal(
    value: Long,
    digits: Int,
): ByteArray = value.toString(8).padStart(digits, '0').toByteArray() + byteArrayOf(0)

private fun put(
    header: ByteArray,
    offset: Int,
    length: Int,
    bytes: ByteArray,
) {
    require(bytes.size <= length) { "a tar header field holds $length bytes, got ${bytes.size}" }
    bytes.copyInto(header, offset)
}
