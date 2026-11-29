package com.moneymanager.bazel.kmp.archive

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ArchiveTest {
    @Test
    fun laterEntryWins() {
        val got = entries(listOf("a.db=common/a.db", "b.csv=common/b.csv", "a.db=jvm/a.db"))

        assertEquals(mapOf("a.db" to "jvm/a.db", "b.csv" to "common/b.csv"), got)
        assertFailsWith<IllegalArgumentException> { entries(listOf("no-separator")) }
    }

    @Test
    fun tarHoldsEveryParentDirectoryAndEachFileWithItsMode() {
        val script = temp("#!/bin/sh\n")
        val jar = temp("jar")

        val tar = tar(mapOf("dist/bin/run" to script.path, "dist/lib/a.jar" to jar.path), mapOf("dist/bin/run" to "0755"))

        assertEquals(
            listOf(
                Entry("dist/", "0000755", '5', 0),
                Entry("dist/bin/", "0000755", '5', 0),
                Entry("dist/bin/run", "0000755", '0', 10),
                Entry("dist/lib/", "0000755", '5', 0),
                Entry("dist/lib/a.jar", "0000555", '0', 3),
            ),
            read(tar),
        )
        assertEquals(0, tar.size % (512 * 20), "padded to whole records")
    }

    @Test
    fun tarIsTheSameBytesEveryTime() {
        val file = temp("x")

        assertContentEquals(tar(mapOf("mm" to file.path)), tar(mapOf("mm" to file.path)))
    }

    @Test
    fun aLongNameSplitsWhereItsUtf8BytesFit() {
        // The last slash leaves a 161-byte prefix; the first, 120 bytes and a 91-byte name.
        val path = "é".repeat(60) + "/" + "b".repeat(40) + "/" + "c".repeat(50)

        assertEquals("é".repeat(60) to "b".repeat(40) + "/" + "c".repeat(50), split(path))
        assertFailsWith<IllegalArgumentException> { split("x".repeat(101)) }
    }

    @Test
    fun anEntryMayStartWithTwoDashes() {
        val options = parse(listOf("--out", "a.jar", "--weird=file", "--mode", "x=0755"))

        assertEquals(mapOf("--weird" to "file"), options.entries)
        assertEquals(mapOf("x" to "0755"), options.modes)
    }

    @Test
    fun aModeForNoEntryIsRefused() {
        assertFailsWith<IllegalArgumentException> { tar(mapOf("mm" to temp("x").path), mapOf("other" to "0755")) }
    }

    private data class Entry(
        val name: String,
        val mode: String,
        val type: Char,
        val size: Long,
    )

    private fun temp(text: String): File = File.createTempFile("archive", null).apply { writeText(text) }

    private fun tar(
        files: Map<String, String>,
        modes: Map<String, String> = emptyMap(),
    ): ByteArray {
        val gz = ByteArrayOutputStream().also { writeTarGz(it, files, modes, defaultMode = "0555") }
        return GZIPInputStream(gz.toByteArray().inputStream()).readBytes()
    }

    private fun read(tar: ByteArray): List<Entry> {
        val entries = mutableListOf<Entry>()
        var offset = 0
        while (tar[offset].toInt() != 0) {
            fun field(
                at: Int,
                length: Int,
            ) = String(tar, offset + at, length).trimEnd('\u0000', ' ')
            val size = field(124, 12).toLong(8)
            assertEquals(TAR_MTIME, field(136, 12).toLong(8))
            val checksum = (0 until 512).sumOf { i -> if (i in 148 until 156) ' '.code else tar[offset + i].toInt() and 0xFF }
            assertEquals(checksum.toLong(), field(148, 8).toLong(8), "checksum of ${field(0, 100)}")
            entries += Entry(field(0, 100), field(100, 8), tar[offset + 156].toInt().toChar(), size)
            offset += 512 + ((size + 511) / 512 * 512).toInt()
        }
        return entries
    }
}
