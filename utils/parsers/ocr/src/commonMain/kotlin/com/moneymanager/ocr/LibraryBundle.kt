package com.moneymanager.ocr

import com.moneymanager.files.absolutePath
import com.moneymanager.files.appDataDirectory
import com.moneymanager.files.writeAtomically
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

internal fun unpackLibraries(entries: List<Pair<String, ByteArray>>): List<String> {
    val version = entries.map { it.first.hashCode() xor it.second.contentHashCode() }.hashCode().toUInt()
    val directory = Path(appDataDirectory(), "native", "ocr-$version")
    return try {
        unpack(directory, entries)
    } catch (e: IOException) {
        val temp = Path(SystemTemporaryDirectory, "mm-ocr-${Random.nextLong().toULong()}")
        try {
            SystemFileSystem.createDirectories(temp, mustCreate = true)
            unpack(temp, entries)
        } catch (fallback: IOException) {
            fallback.addSuppressed(e)
            throw OcrException("Could not unpack the bundled OCR libraries.", fallback)
        }
    }
}

private fun unpack(
    directory: Path,
    entries: List<Pair<String, ByteArray>>,
): List<String> =
    entries.map { entry ->
        val name = entry.first
        val bytes = entry.second
        val file = Path(directory, name)
        if (SystemFileSystem.metadataOrNull(file)?.size != bytes.size.toLong()) writeAtomically(file, bytes)
        absolutePath(file).toString()
    }
