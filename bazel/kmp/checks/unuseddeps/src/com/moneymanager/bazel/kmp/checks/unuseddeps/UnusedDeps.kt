// Fails when a module declares a dependency its JVM compile never used (kmp_unused_deps, #1016): the unused half of
// DAGP's buildHealth. The compile's jdeps file (rules_kotlin's `blaze_deps.Dependencies` proto) says which classpath
// jars it read; a dependency is used when any of its own jars is one of them. What a dependency only re-exports doesn't
// count for it: depend on that directly.
package com.moneymanager.bazel.kmp.checks.unuseddeps

import java.io.File
import kotlin.system.exitProcess

private const val VARINT_PAYLOAD_MASK = 0x7f
private const val VARINT_CONTINUATION_BIT = 0x80

// The jdeps Kind values a compile reads: EXPLICIT, IMPLICIT and INCOMPLETE (only UNUSED, 2, isn't).
internal const val KIND_UNUSED = 2L

internal class Dep(
    val label: String,
    val jars: List<String>,
)

fun main(args: Array<String>) {
    val options = args.toList().chunked(2).associate { [flag, value] -> flag.removePrefix("--") to value }
    try {
        val used = usedJars(File(options.getValue("jdeps")).readBytes())
        val unused = unusedDeps(readDeps(File(options.getValue("deps"))), used)
        if (unused.isNotEmpty()) {
            System.err.println(
                "${options["module"]} declares dependencies its compile never uses:\n  ${unused.joinToString("\n  ")}\n" +
                    "Remove the import or directive that brings each one; one that's only needed at run time (a Metro " +
                    "contributor, an engine found by discovery) is a `# gazelle:kmp_keep_dep`.",
            )
            exitProcess(1)
        }
        File(options.getValue("out")).writeBytes(ByteArray(0))
    } catch (e: Exception) {
        System.err.println(e.message)
        exitProcess(2)
    }
}

/** One line per declared dependency: its label, then its own jars, tab-separated. */
internal fun readDeps(file: File): List<Dep> =
    file.readLines().map { it.split('\t') }.filter { it[0].isNotEmpty() }.map { Dep(it[0], it.drop(1)) }

internal fun unusedDeps(
    declared: List<Dep>,
    used: Set<String>,
): List<String> = declared.filter { dep -> dep.jars.none { it in used } }.map { it.label }.sorted()

/**
 * The jars a compile read, decoding the jdeps proto by hand (Dependencies.dependency = 1 {path = 1, kind = 2}): two
 * fields need no protobuf library.
 */
internal fun usedJars(data: ByteArray): Set<String> {
    val used = mutableSetOf<String>()
    fields(data) { num, value, _ ->
        if (num != 1 || value == null) return@fields
        var jar = ""
        var kind = 0L
        fields(value) { inner, bytes, n ->
            when (inner) {
                1 -> jar = bytes?.decodeToString().orEmpty()
                2 -> kind = n
            }
        }
        if (kind != KIND_UNUSED) used += jar
    }
    return used
}

/** Walks a protobuf message's top-level fields, handing over varints as `n` and length-delimited ones as `value`. */
private fun fields(
    bytes: ByteArray,
    visit: (num: Int, value: ByteArray?, n: Long) -> Unit,
) {
    var at = 0
    fun varint(): Long {
        var n = 0L
        for (shift in 0 until 70 step 7) {
            require(at < bytes.size) { "jdeps: bad varint" }
            val b = bytes[at++].toInt()
            n = n or ((b and VARINT_PAYLOAD_MASK).toLong() shl shift)
            if (b and VARINT_CONTINUATION_BIT == 0) return n
        }
        throw IllegalArgumentException("jdeps: bad varint")
    }
    while (at < bytes.size) {
        val key = varint()
        val num = (key ushr 3).toInt()
        when (val wire = (key and 7).toInt()) {
            0 -> visit(num, null, varint())
            2 -> {
                val length = varint()
                require(length <= bytes.size - at) { "jdeps: truncated field" }
                visit(num, bytes.copyOfRange(at, at + length.toInt()), 0)
                at += length.toInt()
            }
            else -> throw IllegalArgumentException("jdeps: unexpected wire type $wire")
        }
    }
}
