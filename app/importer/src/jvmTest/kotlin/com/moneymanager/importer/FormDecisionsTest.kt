package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Outcome
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.CategoryChoice
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.test.database.read.testReads
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the form for a transaction decides. */
class FormDecisionsTest {
    @Test
    fun `an amount can be about another account and be put back`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val cafe = database.createEntity(EntityKind.ACCOUNT, "Cafe", TIME)
            val [record, transaction] = database.recordAndTransaction()
            val theirs = database.lineIds(record)[1]
            database.decide(RequestDecision.CorrectAccount(theirs, AnswerAccount.Known(cafe)))
            assertEquals(setOf("Current" to "-10", "Cafe" to "10"), database.legs())
            assertEquals(listOf(transaction), database.transactions())
            database.withdrawLast()
            assertEquals(setOf("Current" to "-10", "Shop" to "10"), database.legs())
        }

    @Test
    fun `an account that is typed is made with the same save and goes when that is undone`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val changes = database.changes().size
            val theirs = database.lineIds(database.records().single())[1]
            database.decide(RequestDecision.CorrectAccount(theirs, AnswerAccount.New("Holiday fund")))
            assertEquals(changes + 1, database.changes().size)
            assertEquals(setOf("Current" to "-10", "Holiday fund" to "10"), database.legs())
            database.save(database.undoRequest(database.changes().last(), TIME))
            assertEquals(setOf("Current" to "-10", "Shop" to "10"), database.legs())
        }

    @Test
    fun `an amount can be a fee of an account that paid it`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val current = database.account("Current")
            val theirs = database.lineIds(database.records().single())[1]
            database.decide(RequestDecision.CorrectAccount(theirs, AnswerAccount.Fees(current)))
            assertEquals(setOf("Current" to "-10", "Current Fees" to "10"), database.legs())
        }

    @Test
    fun `a fee can be paid by an account that is typed with it`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val asset =
                database.read.entitiesQueries
                    .entitiesOfKind("ASSET")
                    .awaitAsList()
                    .single()
                    .id
            val record =
                TypedRecord(
                    EventTime.DateOnly(LocalDate(2026, 12, 1)),
                    "",
                    listOf(
                        TypedLine(AnswerAccount.New("Holiday card"), asset, BigDecimal("-2")),
                        TypedLine(AnswerAccount.NewFees("Holiday card"), asset, BigDecimal("2"), feeOf = 0),
                    ),
                )
            database.save(ImportRequest(time = TIME, typed = listOf(record)))
            assertEquals(
                setOf("Current" to "-10", "Shop" to "10", "Holiday card" to "-2", "Holiday card Fees" to "2"),
                database.legs(),
            )
            // One account, which the fee account is that of.
            val names =
                database.read.entitiesQueries
                    .entitiesOfKind("ACCOUNT")
                    .awaitAsList()
                    .map { it.name }
            assertEquals(1, names.count { it == "Holiday card" })
            assertEquals(1, names.count { it == "Holiday card Fees" })
        }

    @Test
    fun `an asset is corrected on both sides at once and one side alone does not add up`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val euro = database.createEntity(EntityKind.ASSET, "EUR", TIME)
            val [mine, theirs] = database.lineIds(database.records().single())
            val one = database.applyRequest(ImportRequest(time = TIME, decisions = listOf(RequestDecision.CorrectAsset(mine, euro))))
            assertEquals(RequestStatus.REFUSED, one.status)
            assertEquals(mapOf("EUR" to "-10", "GBP" to "10"), one.unbalanced.associate { it.asset to it.amount.toString() })
            val both = listOf(RequestDecision.CorrectAsset(mine, euro), RequestDecision.CorrectAsset(theirs, euro))
            database.save(ImportRequest(time = TIME, decisions = both))
            assertEquals(
                listOf("EUR", "EUR"),
                database.testReads.ledgerReadsQueries
                    .allLegs()
                    .awaitAsList()
                    .map { it.asset },
            )
        }

    @Test
    fun `an account and an amount of one request are only checked together`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val [mine, theirs] = database.lineIds(database.records().single())
            val decisions =
                listOf(
                    RequestDecision.CorrectAmounts(mapOf(mine to BigDecimal("-12"))),
                    RequestDecision.CorrectAccount(theirs, AnswerAccount.New("Cafe")),
                    RequestDecision.CorrectAmounts(mapOf(theirs to BigDecimal("12"))),
                )
            database.save(ImportRequest(time = TIME, decisions = decisions))
            assertEquals(setOf("Current" to "-12", "Cafe" to "12"), database.legs())
        }

    @Test
    fun `a report says by how much and what is different`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val [record, transaction] = database.recordAndTransaction()
            val [mine, theirs] = database.lineIds(record)
            val short = RequestDecision.CorrectAmounts(mapOf(mine to BigDecimal("-12")))
            val refused = database.applyRequest(ImportRequest(time = TIME, decisions = listOf(short)))
            assertEquals(listOf("The transaction would not add up: 2 GBP was given, and nobody received it"), refused.problems)
            val both = RequestDecision.CorrectAmounts(mapOf(mine to BigDecimal("-12"), theirs to BigDecimal("12")))
            val difference =
                database
                    .previewRequest(ImportRequest(time = TIME, decisions = listOf(both)))
                    .report.differences
                    .single()
            assertEquals(transaction, difference.transaction)
            assertEquals(
                setOf("Current" to "-10", "Shop" to "10"),
                difference.before
                    ?.amounts
                    .orEmpty()
                    .map { it.account to it.amount.toString() }
                    .toSet(),
            )
            assertEquals(
                setOf("Current" to "-12", "Shop" to "12"),
                difference.after
                    ?.amounts
                    .orEmpty()
                    .map { it.account to it.amount.toString() }
                    .toSet(),
            )
        }

    @Test
    fun `a person can say that a declined payment did happen`() =
        changes { database ->
            val declined = file("Current", "Shop", "-10").withRecords { it.copy(outcome = Outcome.Declined("Declined")) }
            database.save(ImportRequest(listOf(declined), TIME))
            val [record, transaction] = database.recordAndTransaction()
            assertEquals("Declined", database.voidReason(transaction))
            database.decide(RequestDecision.Happened(record))
            assertNull(database.voidReason(transaction))
            database.decide(RequestDecision.Void(record, "Charged twice"))
            assertEquals("Charged twice", database.voidReason(transaction))
            database.withdrawLast()
            database.withdrawLast()
            assertEquals("Declined", database.voidReason(transaction))
        }

    @Test
    fun `a detail is given and taken away without matching anything again`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val [record, transaction] = database.recordAndTransaction()
            // Outdated suggestions are worked out by the next match, and by nothing else.
            database.write.suggestionsQueries.outdateSuggestions()
            val given = database.save(ImportRequest(time = TIME, decisions = listOf(detail(record))))
            assertEquals(listOf("Merchant type" to "Restaurant"), database.details(transaction))
            assertTrue(given.changed)
            assertEquals(emptyList(), given.differences)
            database.decide(RequestDecision.RemoveAttribute(listOf(record), "Merchant type"))
            assertEquals(emptyList(), database.details(transaction))
            database.withdrawLast()
            assertEquals(listOf("Merchant type" to "Restaurant"), database.details(transaction))
            assertTrue(
                database.read.suggestionsQueries
                    .suggestionsAreOutdated()
                    .awaitAsOne(),
            )
            assertEquals(3, database.versions(transaction).size)
        }

    @Test
    fun `many payments are given a category in one change and it is undone as one`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10"), file("Savings", "Cafe", "-5")), TIME))
            val food = database.createCategory("Food", null, TIME)
            val changes = database.changes().size
            val records = database.records()
            database.write.suggestionsQueries.outdateSuggestions()
            database.decide(RequestDecision.Categorise(records, food))
            assertEquals(changes + 1, database.changes().size)
            assertEquals(listOf(food, food), database.categories())
            assertTrue(
                database.read.suggestionsQueries
                    .suggestionsAreOutdated()
                    .awaitAsOne(),
            )
            database.save(database.undoRequest(database.changes().last(), TIME))
            assertEquals(listOf(null, null), database.categories())
        }

    @Test
    fun `a category that is typed is made with the payments that are given it`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10"), file("Savings", "Cafe", "-5")), TIME))
            val food = database.createCategory("Food", null, TIME)
            val [first, second] = database.records()
            val changes = database.changes().size
            // Two groups of one request that type the same name make one category.
            val request =
                ImportRequest(
                    time = TIME,
                    decisions =
                        listOf(
                            RequestDecision.Categorise(listOf(first), CategoryChoice.Named("Groceries", food)),
                            RequestDecision.Categorise(listOf(second), CategoryChoice.Named(" groceries ", food)),
                        ),
                )
            assertEquals(RequestStatus.READY, database.previewRequest(request).report.status)
            assertEquals(
                1,
                database.read.categoriesQueries
                    .activeCategories()
                    .awaitAsList()
                    .size,
            )

            database.save(request)

            assertEquals(changes + 1, database.changes().size)
            val made =
                database.read.categoriesQueries
                    .activeCategories()
                    .awaitAsList()
                    .single { it.id != food }
            assertEquals("Groceries", made.name)
            assertEquals(
                food,
                database.read.categoriesQueries
                    .categoryParent(made.id)
                    .awaitAsOne(),
            )
            assertEquals(listOf<Long?>(made.id, made.id), database.categories())

            // Taking back the payments' decisions leaves the category, which Set-up removes.
            database.save(database.undoRequest(database.changes().last(), TIME))
            assertEquals(listOf(null, null), database.categories())
            assertEquals(
                2,
                database.read.categoriesQueries
                    .activeCategories()
                    .awaitAsList()
                    .size,
            )
        }

    @Test
    fun `a typed category without a name saves nothing`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val request =
                ImportRequest(
                    time = TIME,
                    decisions = listOf(RequestDecision.Categorise(database.records(), CategoryChoice.Named("  "))),
                )
            assertEquals(RequestStatus.REFUSED, database.applyRequest(request).status)
            assertEquals(listOf(null), database.categories())
        }

    @Test
    fun `decisions move to another record of the payment when their source is removed`() =
        changes { database ->
            val first = file("Current", "Shop", "-10")
            val second = file("Current", "Shop", "-10").copied()
            database.save(ImportRequest(listOf(first, second), TIME))
            val transaction = database.transactions().single()
            val food = database.createCategory("Food", null, TIME)
            val cafe = database.createEntity(EntityKind.ACCOUNT, "Cafe", TIME)
            val record = database.recordOfSource("Current")
            val decisions =
                listOf(
                    RequestDecision.Categorise(listOf(record), food),
                    detail(record),
                    RequestDecision.CorrectAccount(database.lineIds(record)[1], AnswerAccount.Known(cafe)),
                )
            database.save(ImportRequest(time = TIME, decisions = decisions))
            database.save(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("Current") to SourceChange.REMOVE)))
            assertEquals(listOf(transaction), database.transactions())
            assertEquals(setOf("Current" to "-10", "Cafe" to "10"), database.legs())
            assertEquals(listOf("Merchant type" to "Restaurant"), database.details(transaction))
            assertEquals(listOf<Long?>(food), database.categories())
        }

    @Test
    fun `a save that changes nothing else is saved at once`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val [record, transaction] = database.recordAndTransaction()
            val request = ImportRequest(time = TIME, decisions = listOf(RequestDecision.CorrectDescription(record, "Lunch")))
            val outcome = database.applyUnlessMore(request, setOf(transaction))
            assertEquals(RequestStatus.SAVED, outcome.report.status)
            assertEquals(RequestStatus.SAVED, outcome.confirm().status)
            assertEquals(
                "Lunch",
                database.read.ledgerQueries
                    .transaction(transaction)
                    .awaitAsOne()
                    .description,
            )
        }

    @Test
    fun `a save that changes more waits to be confirmed`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10"), file("Savings", "Cafe", "-5")), TIME))
            val before = database.legs()
            val other = database.recordOfSource("Savings")
            val first =
                database.read.ledgerQueries
                    .recordTransaction(database.recordOfSource("Current"))
                    .awaitAsOne()
            val request = ImportRequest(time = TIME, decisions = listOf(RequestDecision.CorrectDescription(other, "Lunch")))
            val changes = database.changes().size
            val outcome = database.applyUnlessMore(request, setOf(first))
            assertEquals(RequestStatus.READY, outcome.report.status)
            assertEquals(before, database.legs())
            assertEquals(changes, database.changes().size)
            assertEquals(RequestStatus.SAVED, outcome.confirm().status)
            assertNotEquals(changes, database.changes().size)
        }

    @Test
    fun `the records of an event that is not counted have its oldest record`() =
        changes { database ->
            // Two downloads of one moment give one payment of the bank two amounts.
            val first = file("Card", "Hotel", "-50").identified("First")
            val second = file("Card", "Hotel", "-47").identified("Second")
            val report = database.save(ImportRequest(listOf(first, second), TIME))
            assertEquals(2, report.setAside.size)
            assertEquals(listOf(report.setAside.minOf { it.record }), report.setAside.map { it.event }.distinct())
        }

    private fun detail(record: Long) = RequestDecision.SetAttribute(listOf(record), "Merchant type", "Restaurant")

    private fun FileBatch.identified(source: String): FileBatch {
        val record = batch.records.single().copy(identifiers = setOf(TransactionIdentifier("Bank id", "hold-1")))
        return FileBatch("$source.csv", rows, batch.copy(source = SourceKey(source), records = listOf(record)), source.encodeToByteArray())
    }

    private fun FileBatch.copied(): FileBatch =
        FileBatch("Second.csv", rows, batch.copy(source = SourceKey("Second")), "Second".encodeToByteArray())

    private suspend fun LedgerDatabase.decide(decision: RequestDecision) = save(ImportRequest(time = TIME, decisions = listOf(decision)))

    private suspend fun LedgerDatabase.withdrawLast() =
        decide(
            RequestDecision.Withdraw(
                testReads.decisionReadsQueries
                    .activeDecisions()
                    .awaitAsList()
                    .last(),
            ),
        )

    private suspend fun LedgerDatabase.voidReason(transaction: Long): String? =
        read.ledgerQueries
            .transaction(transaction)
            .awaitAsOne()
            .void_reason

    private suspend fun LedgerDatabase.details(transaction: Long): List<Pair<String, String>> =
        read.attributesQueries
            .transactionAttributes(transaction)
            .awaitAsList()
            .map { it.type to it.value_ }

    private suspend fun LedgerDatabase.categories(): List<Long?> =
        transactions().map { read.categoriesQueries.categoryOfTransaction(it).awaitAsOneOrNull() }

    private suspend fun LedgerDatabase.recordOfSource(source: String): Long {
        val file = read.filesQueries.fileByChecksum(source).awaitAsOne()
        return records().single { read.decisionsQueries.recordSource(it).awaitAsOne() == file }
    }
}
