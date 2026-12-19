package com.moneymanager.core.strategy

import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.SheetContent
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.MatchingWindow
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.csv.CsvParser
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

    /** More than one strategy fits it, so a person chooses, and the file is read again with that one alone. */
    data class Several(
        val strategies: List<String>,
    ) : FileReading
}

/** Finds the strategy among [strategies] that fits [file] and reads it. Each row a rule can't read is in the batch's unread. */
suspend fun readFile(
    file: SourceFile,
    producedAt: Instant,
    strategies: List<Strategy> = builtInStrategies,
): FileReading {
    val parsed = CsvParser().parse(file.bytes.decodeToString())
    val table = Table(FileKind.CSV, file.name, listOf(parsed.headers) + parsed.rows)
    val fitting = recognise(strategies, table)
    val strategy =
        when (fitting.size) {
            0 -> return FileReading.NotRecognised
            1 -> fitting.single()
            else -> return FileReading.Several(fitting.map { it.name })
        }
    val heading = checkNotNull(strategy.heading(table))
    val output = strategy.read(strategy.tableRows(table, heading), file.account)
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
            table.rows.withIndex().associate { [index, values] -> SourceRow(0, index) to values },
            batch,
            original = file.bytes,
            sheets = mapOf(0 to SheetContent(file.name, table.rows[heading])),
        ),
        output.skipped,
    )
}
