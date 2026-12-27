package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.withInMemoryLedger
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
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** Thousands of payments are given a category at once, as "No category yet" does (the Spending design). */
class CategoriseSpeedTest {
    @Test
    fun `five thousand payments are given a category in seconds`() =
        runTest(timeout = 30.minutes) {
            withInMemoryLedger { database ->
                database.applyRequest(ImportRequest(listOf(statement()), TIME)).requireSaved()
                val records = database.records()
                // Some of them refund others, which shows on both.
                val refunds = (0 until REFUNDS).map { RequestDecision.Refund(records[PAYMENTS - 1 - it], records[it]) }
                database.save(ImportRequest(time = TIME, decisions = refunds))
                val food = database.createCategory("Food", null, TIME)
                val home = database.createCategory("Home", null, TIME)

                for (category in listOf(food, home)) {
                    val taken =
                        measureTime {
                            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Categorise(records, category))))
                        }
                    println("categorised=${records.size} in $taken")
                    assertTrue(taken < LIMIT, "Took $taken")
                    // A payment, a refunded one and its refund.
                    for (record in listOf(records[PAYMENTS / 2], records.first(), records.last())) {
                        val transaction =
                            database.read.ledgerQueries
                                .recordTransaction(record)
                                .awaitAsOne()
                        assertEquals(
                            category,
                            database.read.categoriesQueries
                                .categoryOfTransaction(transaction)
                                .awaitAsOne(),
                        )
                    }
                }
            }
        }

    private fun statement(): FileBatch {
        val records =
            (1..PAYMENTS).map { row ->
                val amount = if (row > PAYMENTS - REFUNDS) BigDecimal(-row) else BigDecimal(row)
                ImportRecord(
                    EventTime.DateOnly(LocalDate(2025, 1, 1).plus(row % 700, DateTimeUnit.DAY)),
                    "Payment $row",
                    lines =
                        listOf(
                            line(Standing.Own, "Current", BigDecimal.ZERO - amount, row),
                            line(Standing.Claimed, "Payee ${row % 200}", amount, row),
                        ),
                )
            }
        return FileBatch(
            "current.csv",
            (1..PAYMENTS).associate { SourceRow(0, it) to listOf("$it") },
            ImportBatch(SourceKey("current"), producedAt = TIME.time, reading = Reading("current"), records = records),
            "current".encodeToByteArray(),
        )
    }

    private fun line(
        standing: Standing,
        account: String,
        amount: BigDecimal,
        row: Int,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
        AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
        amount,
        setOf(SourceRow(0, row)),
        listOf(Place.Cell(0, row, 0)),
    )

    private companion object {
        const val PAYMENTS = 5_000

        /** Those of the last rows that are money back. */
        const val REFUNDS = 100
        val LIMIT = 10.seconds
    }
}
