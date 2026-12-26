package com.moneymanager.core.queries

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.ImportLine
import com.moneymanager.core.model.ImportRecord
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.OrderRecord
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.test.core.db.onTestDevice
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

internal val NOW = Instant.parse("2026-12-10T00:00:00Z")

internal fun asset(code: String) =
    AssetRecord(
        identifiers =
            listOf(Fact(if (code.length == 3 && code != "ETH") AssetIdentifier.CurrencyCode(code) else AssetIdentifier.Ticker(code))),
    )

/** One line of a made-up statement. Its row is filled in by [statement]. */
internal fun line(
    account: String,
    amount: String,
    code: String = "GBP",
    standing: Standing = Standing.Claimed,
) = ImportLine(
    standing,
    LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
    asset(code),
    BigDecimal(amount),
    setOf(SourceRow(0, 1)),
    listOf(Place.Cell(0, 1, 0)),
)

internal fun own(
    account: String,
    amount: String,
    code: String = "GBP",
) = line(account, amount, code, Standing.Own)

internal fun record(
    date: String,
    description: String,
    vararg lines: ImportLine,
) = ImportRecord(EventTime.DateOnly(LocalDate.parse(date)), description, lines = lines.toList())

/** A payment from Current to [other]. */
internal fun payment(
    date: String,
    other: String,
    amount: String,
    code: String = "GBP",
) = record(date, "Paid $other", own("Current", "-$amount", code), line(other, amount, code))

internal fun statement(
    source: String,
    records: List<ImportRecord>,
    comparison: String? = null,
    producedAt: Instant = NOW,
    orders: List<OrderRecord> = emptyList(),
): FileBatch {
    val rowed =
        records.mapIndexed { index, record ->
            val row = SourceRow(0, index + 1)
            record.copy(
                lines = record.lines.map { it.copy(rows = setOf(row), places = listOf(Place.Cell(0, row.row, 0))) },
            )
        }
    val batch =
        ImportBatch(SourceKey(source), comparison, producedAt, Reading(source), records = rowed, orders = orders)
    return FileBatch("$source.csv", rowed.indices.associate { SourceRow(0, it + 1) to listOf(source) }, batch, source.encodeToByteArray())
}

internal suspend fun MoneyManagerDatabase.import(vararg files: FileBatch) {
    applyRequest(ImportRequest(files.toList(), NOW.onTestDevice())).requireSaved()
}

internal fun engineLedger(test: suspend (MoneyManagerDatabase) -> Unit) = runTest { withInMemoryLedger { test(it) } }
