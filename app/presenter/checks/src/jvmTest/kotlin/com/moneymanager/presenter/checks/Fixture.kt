package com.moneymanager.presenter.checks

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

internal val NOW = Instant.parse("2026-12-10T00:00:00Z")
internal const val KOINLY = "Koinly"
internal const val CURRENT = "Current"

internal fun line(
    account: String,
    amount: String,
    standing: Standing = Standing.Claimed,
) = ImportLine(
    standing,
    LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
    AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
    BigDecimal(amount),
    setOf(SourceRow(0, 1)),
    listOf(Place.Cell(0, 1, 0)),
)

internal fun record(
    date: String,
    description: String,
    vararg lines: ImportLine,
) = ImportRecord(EventTime.DateOnly(LocalDate.parse(date)), description, lines = lines.toList())

/** A payment out of Current to [other]. */
internal fun payment(
    date: String,
    other: String,
    amount: String,
) = record(date, "Paid $other", line(CURRENT, "-$amount", Standing.Own), line(other, amount))

/** What a statement says Current holds at the end of [date]. */
internal fun balance(
    date: String,
    held: String,
) = record(date, "Balance", line(CURRENT, held, Standing.Stated(StatedFigure.Balance())))

internal fun file(
    source: String,
    records: List<ImportRecord>,
    comparison: String? = null,
): FileBatch {
    val rowed =
        records.mapIndexed { index, record ->
            val row = SourceRow(0, index + 1)
            record.copy(
                lines = record.lines.map { it.copy(rows = setOf(row), places = listOf(Place.Cell(0, row.row, 0))) },
            )
        }
    val batch = ImportBatch(SourceKey(source), comparison, NOW, Reading(source), records = rowed)
    return FileBatch("$source.csv", rowed.indices.associate { SourceRow(0, it + 1) to listOf(source) }, batch, source.encodeToByteArray())
}

internal fun koinly(vararg records: ImportRecord) = file("koinly", records.toList(), KOINLY)

/** A ledger with [files] imported, and its pages. */
internal fun pages(
    vararg files: FileBatch,
    test: suspend (ChecksPages, MoneyManagerDatabase) -> Unit,
) = runTest {
    withTestLedger { ledger ->
        val database = ledger.database
        database.applyRequest(ImportRequest(files.toList(), NOW.onTestDevice())).requireSaved()
        var later = 0L
        val pages = ChecksPages(ledger) { Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice() }
        test(pages, database)
    }
}

/** The record with its own account under another [name]. */
internal fun ImportRecord.renamed(name: String): ImportRecord =
    copy(
        lines =
            lines.map {
                if (it.standing == Standing.Own) line(name, it.amount.toString(), Standing.Own) else it
            },
    )
