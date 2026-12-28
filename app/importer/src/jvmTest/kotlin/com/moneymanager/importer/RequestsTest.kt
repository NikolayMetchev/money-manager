package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Unread
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.PaymentCounts
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.SourceReport
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RequestsTest {
    @Test
    fun `confirming gives the result the preview showed`() =
        requests { database ->
            val request = ImportRequest(listOf(file("Monzo", "Marcus", "-25"), file("Marcus", "Monzo", "25")), TIME)
            val preview = database.previewRequest(request)
            val shown = preview.report
            assertEquals(RequestStatus.READY, shown.status)
            assertTrue(database.legs().isEmpty())
            assertEquals(1, shown.transactionsMade.size)
            assertEquals(listOf("Marcus", "Monzo"), shown.newAccounts.map { it.name })
            assertEquals(listOf("GBP"), shown.newAssets)
            assertEquals(
                listOf(
                    SourceReport(SourceKey("Monzo"), "Monzo.csv", 1, 0, 0, 0, 0, PaymentCounts(added = 1)),
                    SourceReport(SourceKey("Marcus"), "Marcus.csv", 1, 0, 0, 0, 0, PaymentCounts(added = 1)),
                ),
                shown.sources,
            )
            assertTrue(shown.changed)
            val saved = preview.confirm()
            assertEquals(shown.copy(status = RequestStatus.SAVED), saved)
            assertEquals(setOf("Monzo" to "-25", "Marcus" to "25"), database.legs())
            assertEquals(saved.transactionsMade, database.transactions())
        }

    @Test
    fun `a save after the preview makes it stale and confirming saves nothing`() =
        requests { database ->
            assertTrue(database.applyRequest(ImportRequest(listOf(file("Savings", "Shop", "-10")), TIME)).changed)
            val savings = database.accountNamed("savings")
            val preview = database.previewRequest(ImportRequest(listOf(file("Monzo", "Marcus", "-25")), TIME))
            database.applyRequest(ImportRequest(time = TIME, edits = listOf(Edit.Rename(savings, "Rainy day")))).requireSaved()
            val mark =
                database.read.ledgerQueries
                    .mark()
                    .awaitAsOne()
            val stale = preview.confirm()
            assertEquals(RequestStatus.STALE, stale.status)
            assertFalse(stale.changed)
            assertEquals(
                mark,
                database.read.ledgerQueries
                    .mark()
                    .awaitAsOne(),
            )
            assertEquals(setOf("Rainy day" to "-10", "Shop" to "10"), database.legs())
        }

    @Test
    fun `a form saves an edit and a decision together`() =
        requests { database ->
            database.applyRequest(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME)).requireSaved()
            val current = database.accountNamed("current")
            val record = database.records().single()
            val transaction = database.transactions().single()
            val bothDebited = database.lineIds(record).associateWith { BigDecimal("-12") }
            val form =
                ImportRequest(
                    time = TIME,
                    edits = listOf(Edit.Rename(current, "Main account")),
                    decisions = listOf(RequestDecision.CorrectAmounts(bothDebited)),
                )
            val refused = database.applyRequest(form)
            assertEquals(RequestStatus.REFUSED, refused.status)
            assertEquals(setOf("Current" to "-10", "Shop" to "10"), database.legs())

            val lines = database.lineIds(record)
            val amounts = mapOf(lines[0] to BigDecimal("-12"), lines[1] to BigDecimal("12"))
            val shown = database.previewRequest(form.copy(decisions = listOf(RequestDecision.CorrectAmounts(amounts)))).report
            assertEquals(listOf(transaction), shown.transactionsChanged)
            assertEquals(setOf("Current" to "-10", "Shop" to "10"), database.legs())
            val saved = database.applyRequest(form.copy(decisions = listOf(RequestDecision.CorrectAmounts(amounts))))
            assertEquals(shown.copy(status = RequestStatus.SAVED), saved)
            assertEquals(setOf("Main account" to "-12", "Shop" to "12"), database.legs())
        }

    @Test
    fun `a refused part saves nothing and says why`() =
        requests { database ->
            database.applyRequest(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME)).requireSaved()
            val mark =
                database.read.ledgerQueries
                    .mark()
                    .awaitAsOne()
            val record = database.records().single()
            val refused =
                database.applyRequest(
                    ImportRequest(
                        listOf(file("Savings", "Shop", "-5")),
                        TIME,
                        decisions = listOf(RequestDecision.Void(record, " ")),
                    ),
                )
            assertEquals(RequestStatus.REFUSED, refused.status)
            assertEquals(listOf("A void decision needs a reason"), refused.problems)
            assertEquals(
                mark,
                database.read.ledgerQueries
                    .mark()
                    .awaitAsOne(),
            )
            assertEquals(setOf("Current" to "-10", "Shop" to "10"), database.legs())
            assertEquals(
                RequestStatus.REFUSED,
                database.previewRequest(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Void(record, "")))).confirm().status,
            )
            val conflicting =
                database.applyRequest(
                    ImportRequest(
                        listOf(file("Current", "Shop", "-10")),
                        TIME,
                        sourceChanges = mapOf(SourceKey("Current") to SourceChange.REMOVE),
                    ),
                )
            assertEquals(listOf("Conflicting actions for one source"), conflicting.problems)
        }

    @Test
    fun `the report counts each source and what is left for a person`() =
        requests { database ->
            val first = file("Current", "Shop", "-10")
            val unreadRow = SourceRow(0, 2)
            val broken =
                FileBatch(
                    first.fileName,
                    first.rows + (unreadRow to listOf("broken")),
                    first.batch.copy(unread = listOf(Unread(unreadRow, "Invalid amount"))),
                    first.original,
                )
            val read = database.applyRequest(ImportRequest(listOf(broken), TIME))
            val unread = broken.batch.unread
            val counted = SourceReport(SourceKey("Current"), "Current.csv", 1, 0, 0, 0, 1, unread = unread)
            assertEquals(listOf(counted.copy(payments = PaymentCounts(added = 1))), read.sources)

            val again = database.applyRequest(ImportRequest(listOf(broken), TIME))
            assertEquals(RequestStatus.SAVED, again.status)
            assertFalse(again.changed)
            assertEquals(listOf(counted.copy(new = 0, same = 1, payments = PaymentCounts(known = 1))), again.sources)

            val transaction = database.transactions().single()
            val removed =
                database.applyRequest(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("Current") to SourceChange.REMOVE)))
            assertEquals(
                listOf(SourceReport(SourceKey("Current"), "Current.csv", 0, 0, 1, 0, 0, PaymentCounts(removed = 1))),
                removed.sources,
            )
            assertEquals(listOf(transaction), removed.transactionsRemoved)
            assertTrue(database.legs().isEmpty())
        }

    private fun requests(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertTrue(database.integrityProblems().isEmpty(), database.integrityProblems().toString())
            }
        }

    private suspend fun LedgerDatabase.accountNamed(key: String): Long =
        this.testReads.entityReadsQueries
            .findEntityNames("ACCOUNT", key)
            .awaitAsOne()

    private suspend fun LedgerDatabase.records(): List<Long> =
        this.read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.record_id }

    private suspend fun LedgerDatabase.lineIds(record: Long): List<Long> =
        this.read.ledgerQueries
            .recordLines(record)
            .awaitAsList()
            .map { it.id }

    private suspend fun LedgerDatabase.transactions(): List<Long> =
        this.read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .sorted()

    private suspend fun LedgerDatabase.legs(): Set<Pair<String, String>> =
        this.testReads.ledgerReadsQueries
            .allLegs()
            .awaitAsList()
            .map { it.account to BigDecimal(it.amount).toString() }
            .toSet()
}
