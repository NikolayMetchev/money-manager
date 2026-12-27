package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Gap
import com.moneymanager.domain.model.GapKind
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/** One request takes back all that another did, and is one change itself. */
class UndoChangeTest {
    @Test
    fun `a whole form is undone by one request`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10"), file("House fund", "House", "-900")), TIME))
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", TIME)
            val current = database.account("Current")
            val transactions = database.transactions()
            val record = database.records().first()
            val [mine, theirs] = database.lineIds(record)
            val card = TypedFact.AccountId(AccountIdentifier.CardLastFour("7721"))
            val before = database.shown()
            database.save(
                ImportRequest(
                    time = TIME,
                    edits =
                        listOf(
                            Edit.Rename(current, "Main account"),
                            Edit.AddFacts(current, listOf(TypedFact.Owner(jo), card)),
                            Edit.Create(EntityKind.ACCOUNT, "Holiday fund"),
                        ),
                    decisions =
                        listOf(
                            RequestDecision.CorrectDate(record, EventTime.DateOnly(LocalDate(2026, 11, 30))),
                            RequestDecision.CorrectDescription(record, "Groceries"),
                            RequestDecision.CorrectAmounts(mapOf(mine to BigDecimal("-12"), theirs to BigDecimal("12"))),
                            RequestDecision
                                .TypeWorth(
                                    database.account("House"),
                                    database.pound(),
                                    BigDecimal("950"),
                                    Instant.parse("2026-12-02T00:00:00Z"),
                                ),
                        ),
                ),
            )
            assertTrue("Main account" to "-12" in database.legs())
            assertEquals(1, database.accountWorth("House").size)

            val changes = database.changes().size
            val undo = database.undoRequest(database.changes().last(), TIME)
            val shown = database.previewRequest(undo).report
            assertEquals(emptyList(), shown.sources, "What was typed is no file")
            database.save(undo)

            assertEquals(changes + 1, database.changes().size)
            assertEquals(before, database.shown())
            assertEquals(transactions, database.transactions())
            assertEquals(emptyList(), database.accountWorth("House"))
            // Its change and the one that undid it both left how the payment was before.
            assertEquals(2, database.versions(transactions.first()).size)
        }

    @Test
    fun `an answer to a gap is undone whichever account it opened`() =
        changes { database ->
            val withdrawal =
                file("Current", "Shop", "-10").withRecords { it.copy(lines = it.lines.take(1), gaps = listOf(Gap("Fee", GapKind.PART))) }
            database.save(ImportRequest(listOf(withdrawal), TIME))
            val record = database.records().single()
            val before = database.shown()
            for (fees in listOf(AnswerAccount.New("Fees"), AnswerAccount.Fees(database.account("Current")))) {
                val lines =
                    listOf(
                        AnswerLine(fees, database.pound(), BigDecimal("1")),
                        AnswerLine(AnswerAccount.Unknown, database.pound(), BigDecimal("9")),
                    )
                database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.AnswerGap(record, "Fee", lines))))
                assertTrue(database.openGaps().isEmpty())
                database.undoLast()
                assertEquals(before, database.shown())
                assertEquals(1, database.openGaps().size)
            }
        }

    @Test
    fun `adding files and deciding about them is undone and an undo of a removal brings them back`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val old = SourceKey("Current")
            database.save(ImportRequest(listOf(file("Savings", "Cafe", "-5")), TIME, sourceChanges = mapOf(old to SourceChange.REMOVE)))
            val undo = database.undoRequest(database.changes().last(), TIME)
            assertEquals(mapOf(old to SourceChange.RESTORE, SourceKey("Savings") to SourceChange.REMOVE), undo.sourceChanges)
            database.save(undo)
            assertEquals(setOf("Current" to "-10", "Shop" to "10"), database.legs())
            database.undoLast()
            assertEquals(setOf("Savings" to "-5", "Cafe" to "5"), database.legs())
        }

    @Test
    fun `what a person took away from an account is typed again`() =
        changes { database ->
            val account = database.createEntity(EntityKind.ACCOUNT, "Holiday fund", TIME)
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", TIME)
            val card = TypedFact.AccountId(AccountIdentifier.CardLastFour("7721"))
            database.addEntityFacts(account, listOf(TypedFact.Name("Holidays"), TypedFact.Owner(jo), card), TIME)
            val before = database.shown()
            val removals = listOf(TypedFact.Name("Holidays"), TypedFact.Owner(jo), card).map { Edit.RemoveFact(account, it) }
            database.save(ImportRequest(time = TIME, edits = removals))
            assertEquals(listOf("Holiday fund"), database.entityDetails(account).names)
            database.undoLast()
            assertEquals(before, database.shown())
        }

    @Test
    fun `what was done again since stays`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val added = database.changes().last()
            val account = database.createEntity(EntityKind.ACCOUNT, "Holiday fund", TIME)
            val created = database.changes().last()
            database.renameEntity(account, "Holidays", TIME)
            database.save(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("Current") to SourceChange.REMOVE)))
            database.save(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("Current") to SourceChange.RESTORE)))
            assertFailsWith<IllegalArgumentException> { database.undoRequest(added, TIME) }
            database.save(database.undoRequest(created, TIME))
            assertEquals("Holidays", database.entityDetails(account).name)
        }

    @Test
    fun `what can not be undone says why`() =
        changes { database ->
            val read = file("Current", "Shop", "-10")
            database.save(ImportRequest(listOf(read), TIME))
            database.save(ImportRequest(listOf(read.withRecords { it.copy(description = "Payment") }), TIME))
            assertEquals(UndoRefusal.READ_AGAIN, database.refused(database.changes().last()).reason)
            val account = database.createEntity(EntityKind.ACCOUNT, "Holiday fund", TIME)
            database.deleteEntity(account, TIME)
            val deleted = database.refused(database.changes().last())
            assertEquals(UndoRefusal.DELETED, deleted.reason)
            assertEquals(
                "What this deleted has to be added again",
                assertFailsWith<IllegalArgumentException> { database.undoRequest(database.changes().last(), TIME) }.message,
            )
            assertEquals("There is no change 99", assertFailsWith<IllegalArgumentException> { database.undoRequest(99, TIME) }.message)
        }

    private suspend fun MoneyManagerDatabase.undoLast() = save(undoRequest(changes().last(), TIME))

    private suspend fun MoneyManagerDatabase.refused(change: Long): UndoPlan.Refused = assertIs<UndoPlan.Refused>(planUndo(change, TIME))

    private suspend fun MoneyManagerDatabase.pound(): Long =
        entitiesQueries
            .entitiesOfKind("ASSET")
            .awaitAsList()
            .single()
            .id

    /** Everything a person sees of the ledger: payments, amounts, and what is known of each account and person. */
    private suspend fun MoneyManagerDatabase.shown(): Map<String, Any> =
        buildMap {
            for (transaction in transactions()) {
                val stored = ledgerQueries.transaction(transaction).awaitAsOne()
                put("transaction $transaction", listOf(stored.event_date, stored.description))
            }
            put("legs", legs())
            for (kind in EntityKind.entries) {
                // An account that only a removed source names keeps its row, so that restoring the source finds it.
                val named = entities(kind).filter { it.names.isNotEmpty() || it.identifiers.isNotEmpty() }
                for (details in named) {
                    val facts = listOf(details.name, details.names.toSet(), details.identifiers.toSet(), details.owners)
                    put("$kind ${details.id}", facts)
                }
            }
        }
}
