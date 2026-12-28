package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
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
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The engine on each platform's own database, kept open and opened again. */
class ReopenedDatabaseTest {
    @Test
    fun a_reopened_database_keeps_its_data_and_takes_more() =
        runTest {
            val ledgers = testLedgers()
            try {
                ledgers.store.open(ledgers.location).use {
                    it.database.applyRequest(spend(1, "-5.00")).requireSaved()
                }

                ledgers.store.open(ledgers.location).use {
                    assertEquals(listOf("-5", "5"), it.database.balances())
                    it.database.applyRequest(spend(2, "-2.50")).requireSaved()
                    assertEquals(listOf("-7.5", "7.5"), it.database.balances())
                    assertEquals(emptyList(), it.database.integrityProblems())
                }
            } finally {
                ledgers.delete()
            }
        }

    @Test
    fun reads_keep_working_while_an_import_is_writing() =
        runTest(timeout = 2.minutes) {
            val ledgers = testLedgers()
            try {
                ledgers.store.open(ledgers.location).use { ledger ->
                    val database = ledger.database
                    val imports =
                        async(Dispatchers.Default) {
                            repeat(IMPORTS) { database.applyRequest(spend(it, "-1.00")).requireSaved() }
                        }
                    val reads =
                        launch(Dispatchers.Default) {
                            while (imports.isActive) {
                                database.testReads.ledgerReadsQueries
                                    .allLegs()
                                    .awaitAsList()
                                // In a test on web the database answers without a turn of the event loop, which the writer needs.
                                delay(1.milliseconds)
                            }
                        }
                    imports.await()
                    reads.join()

                    assertTrue(database.balances().isNotEmpty())
                }
            } finally {
                ledgers.delete()
            }
        }

    private suspend fun LedgerDatabase.balances(): List<String> =
        testReads.ledgerReadsQueries
            .allLegs()
            .awaitAsList()
            .groupBy { it.account }
            .values
            .map { legs -> legs.fold(BigDecimal("0")) { sum, leg -> sum + BigDecimal(leg.amount) } }
            .sorted()
            .map { it.toString() }

    private fun spend(
        number: Int,
        amountText: String,
    ): ImportRequest {
        val row = SourceRow(0, 1)
        val asset = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
        val amount = BigDecimal(amountText)

        fun line(
            standing: Standing,
            name: String,
            value: BigDecimal,
        ) = ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList())),
            asset,
            value,
            setOf(row),
            listOf(Place.Cell(0, 1, 0)),
        )
        val record =
            ImportRecord(
                EventTime.DateOnly(LocalDate(2026, 1, 1 + number % 28)),
                "Spend $number",
                lines = listOf(line(Standing.Own, "Checking", amount), line(Standing.Claimed, "Coffee Shop", -amount)),
            )
        val batch = ImportBatch(SourceKey("$number"), producedAt = NOW, reading = Reading("test"), records = listOf(record))
        return ImportRequest(
            listOf(FileBatch("$number.csv", mapOf(row to listOf(amountText)), batch, "$number".encodeToByteArray())),
            NOW.onTestDevice(),
        )
    }

    private companion object {
        const val IMPORTS = 20
        val NOW = Instant.parse("2026-12-01T00:00:00Z")
    }
}
