package com.moneymanager.core.strategy

import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.SheetContent
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.MatchingWindow
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlin.time.Instant

/** A file as it was found, and the account a person chose for it, if any. */
class SourceFile(
    val name: String,
    val bytes: ByteArray,
    val account: AccountRecord? = null,
)

/** What came of reading a file. */
sealed interface FileReading {
    data class Read(
        val file: FileBatch,
        /** Rows a rule left out, with the reason it gave. They are not imported. */
        val skipped: Map<SourceRow, String>,
    ) : FileReading

    /** No strategy fits it. */
    data object NotRecognised : FileReading

    /** It isn't a file the app can read, or isn't what its name says. */
    data class CannotRead(
        val reason: String,
    ) : FileReading

    /** More than one strategy fits it, so a person chooses, and the file is read again with that one alone. */
    data class Several(
        val strategies: List<String>,
    ) : FileReading
}

/**
 * Finds the strategy among [strategies] that fits [file] and reads it: every sheet it fits, so a workbook's sheets are one batch.
 * Each row a rule can't read is in the batch's unread.
 */
suspend fun readFile(
    file: SourceFile,
    producedAt: Instant,
    strategies: List<Strategy> = builtInStrategies,
): FileReading {
    val kind = fileKindOf(file.name) ?: return FileReading.CannotRead("""The app doesn't read files called "${file.name}"""")
    val sheets =
        try {
            sheetsOf(kind, file.name, file.bytes)
        } catch (refusal: IllegalArgumentException) {
            return FileReading.CannotRead(refusal.message ?: "${file.name} can't be read as ${kind.name}")
        } catch (refusal: UnsupportedOperationException) {
            return FileReading.CannotRead(refusal.message ?: "${kind.name} files can't be read here")
        }
    val fitting = strategies.filter { strategy -> sheets.any { strategy.fits(it) } }
    val strategy =
        when (fitting.size) {
            0 -> return FileReading.NotRecognised
            1 -> fitting.single()
            else -> return FileReading.Several(fitting.map { it.name })
        }
    val read = sheets.filter { strategy.fits(it) }.associateWith { checkNotNull(strategy.heading(it)) }
    val output = strategy.read(read.flatMap { [sheet, heading] -> strategy.tableRows(sheet, heading) }, file.account)
    val checksum =
        CryptographyProvider.Default
            .get(SHA256)
            .hasher()
            .hash(file.bytes)
            .toHexString()
    val batch =
        ImportBatch(
            source = SourceKey(checksum),
            comparison = strategy.comparison,
            producedAt = producedAt,
            reading = Reading(strategy.name, account = file.account, institution = strategy.institution),
            matchingWindow = strategy.settings.matchingWindow?.let { MatchingWindow(it) },
            records = output.records,
            entities = output.entities,
            unread = output.unread,
            orders = output.orders,
        )
    return FileReading.Read(
        FileBatch(
            file.name,
            sheets
                .flatMap { sheet -> sheet.rows.mapIndexed { index, values -> SourceRow(sheet.sheet, index) to values } }
                .toMap(),
            batch,
            original = file.bytes,
            sheets =
                sheets.associate { sheet ->
                    sheet.sheet to SheetContent(sheet.sheetName ?: file.name, read[sheet]?.let { sheet.rows[it] }.orEmpty())
                },
        ),
        output.skipped,
    )
}
