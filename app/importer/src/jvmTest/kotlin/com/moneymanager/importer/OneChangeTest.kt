package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.ImportSubLine
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.observationmatcher.nameKey
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a change says of itself, and what it keeps of how things were before it. */
class OneChangeTest {
    @Test
    fun `a request with files and edits and decisions is one change of its device`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val record = database.records().single()
            val phone = Device("a phone, told from others by this", "Phone")
            database.save(
                ImportRequest(
                    listOf(file("Savings", "Cafe", "-5")),
                    ChangeStamp(TIME.time, phone),
                    edits =
                        listOf(
                            Edit.Rename(database.account("Current"), "Main account"),
                            Edit.Create(EntityKind.PERSON, "Jo Bloggs"),
                        ),
                    decisions =
                        listOf(
                            RequestDecision.CorrectDate(record, EventTime.DateOnly(LocalDate(2026, 11, 30))),
                            RequestDecision.CorrectDescription(record, "Groceries"),
                        ),
                ),
            )
            assertEquals(listOf("Test computer", "Phone"), database.changes().map { database.deviceOf(it) })
        }

    @Test
    fun `two decisions about one payment keep it once as it was before both`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val [record, transaction] = database.recordAndTransaction()
            val decisions =
                listOf(
                    RequestDecision.CorrectDate(record, EventTime.DateOnly(LocalDate(2026, 11, 30))),
                    RequestDecision.CorrectDescription(record, "Groceries"),
                )
            database.save(ImportRequest(time = TIME, decisions = decisions))
            val before = database.versions(transaction).single()
            assertTrue(""""date":"2026-12-01"""" in before && """"description":"Transfer"""" in before, before)
        }

    @Test
    fun `both sides of a payment can be two decisions of one request`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val [record, transaction] = database.recordAndTransaction()
            val [mine, theirs] = database.lineIds(record)
            val one = RequestDecision.CorrectAmounts(mapOf(mine to BigDecimal("-12")))
            val other = RequestDecision.CorrectAmounts(mapOf(theirs to BigDecimal("12")))
            assertEquals(RequestStatus.REFUSED, database.applyRequest(ImportRequest(time = TIME, decisions = listOf(one))).status)
            database.save(ImportRequest(time = TIME, decisions = listOf(one, other)))
            assertEquals(setOf("Current" to "-12", "Shop" to "12"), database.legs())
            assertEquals(listOf(transaction), database.transactions())
        }

    @Test
    fun `nothing written is no change`() =
        changes { database ->
            database.save(ImportRequest(time = TIME))
            assertTrue(database.changes().isEmpty())
        }

    @Test
    fun `only a real difference is kept`() =
        changes { database ->
            val read = file("Current", "Shop", "-10")
            database.save(ImportRequest(listOf(read), TIME))
            val [record, transaction] = database.recordAndTransaction()
            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.CorrectDescription(record, "Transfer"))))
            assertEquals(2, database.changes().size)
            assertTrue(database.versions(transaction).isEmpty())
        }

    @Test
    fun `a change says which transactions it made and what it did to each source`() =
        changes { database ->
            val read = file("Current", "Shop", "-10")
            database.save(ImportRequest(listOf(read), TIME))
            val transaction = database.transactions().single()
            database.save(ImportRequest(listOf(read.withRecords { it.copy(description = "Payment") }), TIME))
            val key = SourceKey("Current")
            for (action in listOf(SourceChange.REMOVE, SourceChange.RESTORE, SourceChange.REMOVE)) {
                database.save(ImportRequest(time = TIME, sourceChanges = mapOf(key to action)))
            }
            database.save(ImportRequest(listOf(read), TIME))
            val changes = database.changes()
            assertEquals(
                listOf("ADDED", "READ_AGAIN", "REMOVED", "RESTORED", "REMOVED", "RESTORED"),
                changes.map { change ->
                    database.read.queriesQueries
                        .changeSources(change)
                        .awaitAsOne()
                        .action
                },
            )
            val made =
                changes.map {
                    database.read.queriesQueries
                        .changeTransactionsMade(it)
                        .awaitAsList()
                }
            assertEquals(listOf(1, 0, 0, 1, 0, 1), made.map { it.size })
            assertEquals(listOf(transaction), made.first())
            assertEquals(
                changes.first(),
                database.testReads.decisionReadsQueries
                    .transactionMade(transaction)
                    .awaitAsOne(),
            )
        }

    @Test
    fun `an earlier version has the parts and how a fee was worked out`() =
        changes { database ->
            val payslip = file("Payroll", "Bank", "-1000")
            val parts = listOf(ImportSubLine("Gross pay", BigDecimal("-1200.5")), ImportSubLine("Income tax", BigDecimal("200.5")))
            val withParts = payslip.withRecords { it.copy(lines = listOf(it.lines[0].copy(subLines = parts), it.lines[1])) }
            database.save(ImportRequest(listOf(withParts), TIME))
            val payment = database.transactions().single()

            val hash = setOf(TransactionIdentifier("Transaction hash", "0xabc"))
            val sent = file("Exchange", "Wallet", "-1").withRecords { it.copy(identifiers = hash) }
            val arrived = file("Wallet", "Exchange", "0.9995").withRecords { it.copy(identifiers = hash) }
            database.save(ImportRequest(listOf(sent, arrived), TIME))
            val transfer = database.transactions().single { it != payment }

            val decisions =
                database.records().map { RequestDecision.CorrectDescription(it, "Something else") }
            database.save(ImportRequest(time = TIME, decisions = decisions))
            val payBefore = database.versions(payment).single()
            assertTrue("""{"description":"Gross pay","amount":"-1200.5"}""" in payBefore, payBefore)
            val transferBefore = database.versions(transfer).single()
            assertTrue("Worked out: 1 was sent, and 0.9995 arrived" in transferBefore, transferBefore)
        }

    @Test
    fun `withdrawing a category keeps how the payment was`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val transaction = database.transactions().single()
            val food = database.createCategory("Food", null, TIME)
            database.categorise(listOf(database.recordIn(transaction)), food, TIME)
            val decision =
                database.read.decisionsQueries
                    .decisionsOfChangeInForce(database.changes().last())
                    .awaitAsOne()
            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Withdraw(decision))))
            val versions = database.versions(transaction)
            assertEquals(2, versions.size)
            assertFalse("Food" in versions.first())
            assertTrue(""""category":["Food"]""" in versions.last(), versions.last())
        }

    @Test
    fun `a transaction made and gone in one request leaves no trace`() =
        changes { database ->
            val first = file("Current", "Savings", "-10")
            val second = file("Savings", "Current", "10")
            database.save(ImportRequest(listOf(first), TIME))
            val before = database.transactions()
            database.save(
                ImportRequest(
                    listOf(second),
                    TIME,
                    sourceChanges = mapOf(SourceKey("Current") to SourceChange.REMOVE),
                ),
            )
            val last = database.changes().last()
            val made =
                database.read.queriesQueries
                    .changeTransactionsMade(last)
                    .awaitAsList()
            assertEquals(database.transactions() - before.toSet(), made)
        }
}

internal fun FileBatch.withRecords(change: (ImportRecord) -> ImportRecord): FileBatch =
    FileBatch(fileName, rows, batch.copy(records = batch.records.map(change)), original)

internal fun changes(test: suspend (LedgerDatabase) -> Unit) =
    runTest {
        withInMemoryLedger { database ->
            test(database)
            assertEquals(emptyList(), database.integrityProblems())
        }
    }

internal suspend fun LedgerDatabase.save(request: ImportRequest): ImportReport = applyRequest(request).requireSaved()

internal suspend fun LedgerDatabase.changes(): List<Long> = read.ledgerQueries.changes().awaitAsList()

internal suspend fun LedgerDatabase.deviceOf(change: Long): String =
    testReads.sourceReadsQueries
        .deviceForChange(change)
        .awaitAsOne()
        .name

internal suspend fun LedgerDatabase.versions(transaction: Long): List<String> =
    read.decisionsQueries
        .transactionVersions(transaction)
        .awaitAsList()
        .map { it.content }

internal suspend fun LedgerDatabase.records(): List<Long> =
    read.ledgerQueries
        .matchedRecords()
        .awaitAsList()
        .map { it.record_id }

internal suspend fun LedgerDatabase.transactions(): List<Long> =
    read.ledgerQueries
        .matchedRecords()
        .awaitAsList()
        .map { it.transaction_id }
        .distinct()
        .sorted()

internal suspend fun LedgerDatabase.recordAndTransaction(): Pair<Long, Long> = records().single() to transactions().single()

internal suspend fun LedgerDatabase.lineIds(record: Long): List<Long> =
    read.ledgerQueries
        .recordLines(record)
        .awaitAsList()
        .map { it.id }

internal suspend fun LedgerDatabase.account(name: String): Long =
    testReads.entityReadsQueries.findEntityNames("ACCOUNT", nameKey(name)).awaitAsOne()

internal suspend fun LedgerDatabase.legs(): Set<Pair<String, String>> =
    testReads.ledgerReadsQueries
        .allLegs()
        .awaitAsList()
        .map { it.account to BigDecimal(it.amount).toString() }
        .toSet()

internal suspend fun LedgerDatabase.recordIn(transaction: Long): Long =
    read.ledgerQueries
        .transactionRecords(transaction)
        .awaitAsList()
        .first()
        .id
