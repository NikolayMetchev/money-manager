package com.moneymanager.session

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LedgerLockedException
import com.moneymanager.database.writer.write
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
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.MATCHING_RULES
import com.moneymanager.importer.RulesOpening
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.openForWriting
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class RulesReviewTest {
    @Test
    fun `a session reviews older rules before importing another file`() =
        runTest {
            val files = testLedgers()
            val file = files.location
            val store = files.store
            val databases = Databases(store, MapSettings(), rules = RulesCheck(backgroundScope, { stamp }, "2.3.0"))
            try {
                store.open(file).use { ledger ->
                    val database = ledger.database
                    assertEquals(RequestStatus.SAVED, database.import("Bank", 1))
                    val transaction =
                        database.read.ledgerQueries
                            .matchedRecords()
                            .awaitAsList()
                            .first()
                            .transaction_id
                    // Simulate a reportable difference in what the older rules concluded.
                    database.write.ledgerQueries.deleteTransaction(transaction)
                    database.write.decisionsQueries.saveChangeRules(
                        database.insertTestChange(stamp.time.toString()),
                        (MATCHING_RULES - 1).toLong(),
                    )
                }

                val ledger = databases.open(file)
                val review = assertNotNull(databases.rulesReview.value)
                assertEquals(1, review.report.transactionsMade.size)
                assertEquals(REVIEW_RULES, ledger.writeLock)
                assertEquals(
                    emptyList(),
                    ledger.database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList(),
                )

                assertEquals(RequestStatus.REFUSED, ledger.database.import("Savings", 2))

                ledger.lockWrites("The cloud copy is newer.")
                assertFailsWith<LedgerLockedException> { databases.acceptRules(review) }
                ledger.unlockWrites()
                assertEquals(REVIEW_RULES, ledger.writeLock)

                databases.acceptRules(review)
                assertNull(databases.rulesReview.value)
                assertNull(ledger.writeLock)
                assertEquals(RequestStatus.SAVED, ledger.database.import("Savings", 2))

                databases.close()
                assertNull(databases.open(file).writeLock)
                assertNull(databases.rulesReview.value)
            } finally {
                databases.close()
                files.delete()
            }
        }

    @Test
    fun `a session opens a ledger with newer rules read-only`() =
        runTest {
            val files = testLedgers()
            val file = files.location
            val store = files.store
            val databases = Databases(store, MapSettings(), rules = RulesCheck(backgroundScope, { stamp }, "2.3.0"))
            try {
                store.open(file).use { ledger ->
                    assertEquals(RequestStatus.SAVED, ledger.database.import("Bank", 1))
                    assertEquals(RulesOpening.Ready, ledger.database.openForWriting("9.0.0", stamp, MATCHING_RULES + 1))
                }

                val ledger = databases.open(file)
                assertEquals(UPDATE_APP, ledger.writeLock)
                assertNull(databases.rulesReview.value)
                ledger.unlockWrites()
                assertEquals(UPDATE_APP, ledger.writeLock)
            } finally {
                databases.close()
                files.delete()
            }
        }

    private suspend fun LedgerDatabase.import(
        name: String,
        day: Int,
    ): RequestStatus {
        val row = SourceRow(0, 1)
        val asset = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))

        fun line(
            account: String,
            standing: Standing,
            amount: String,
        ) = ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
            asset,
            BigDecimal(amount),
            setOf(row),
            listOf(Place.Cell(0, 1, 0)),
        )

        val batch =
            FileBatch(
                "$name.csv",
                mapOf(row to listOf(name)),
                ImportBatch(
                    SourceKey(name),
                    producedAt = stamp.time,
                    reading = Reading(name),
                    records =
                        listOf(
                            ImportRecord(
                                EventTime.DateOnly(LocalDate(2026, 12, day)),
                                "Payment",
                                lines = listOf(line(name, Standing.Own, "-50"), line("Shop", Standing.Claimed, "50")),
                            ),
                        ),
                ),
                name.encodeToByteArray(),
            )
        return applyRequest(ImportRequest(listOf(batch), stamp)).status
    }

    private companion object {
        val stamp = Instant.parse("2026-12-29T00:00:00Z").onTestDevice()
    }
}
