package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.test.database.read.testReads
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What History needs: what undoing leaves out, what undid what, categories, accounts, erasing and changes of nothing. */
class HistoryRecordsTest {
    @Test
    fun `a category is made and changed and removed by requests which can be undone and done again`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val record = database.records().single()
            database.edit(Edit.CreateCategory("Food"))
            val made = database.changes().last()
            val food =
                database.read.categoriesQueries
                    .activeCategories()
                    .awaitAsList()
                    .single()
                    .id
            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Categorise(listOf(record), food))))
            database.edit(Edit.ChangeCategory(food, "Eating", null))
            val renamed = database.changes().last()
            database.edit(Edit.CreateCategory("Home"))
            val home =
                database.read.categoriesQueries
                    .activeCategories()
                    .awaitAsList()
                    .single { it.id != food }
                    .id

            val removal = ImportRequest(time = TIME, edits = listOf(Edit.RemoveCategory(food, home)))
            val preview = database.previewRequest(removal).report
            assertEquals(RequestStatus.READY, preview.status)
            assertEquals("Eating", database.categoryName(food))
            database.save(removal)
            assertEquals(home, database.categoryOf(record))
            val removed = database.changes().last()

            database.save(database.undoRequest(removed, TIME))
            assertEquals("Eating", database.categoryName(food))
            assertEquals(food, database.categoryOf(record))
            assertEquals(
                removed,
                database.testReads.decisionReadsQueries
                    .undoneByChange(database.changes().last())
                    .awaitAsOne(),
            )
            assertEquals(
                listOf(database.changes().last()),
                database.testReads.decisionReadsQueries
                    .undoesOfChange(removed)
                    .awaitAsList(),
            )

            database.undoLast()
            assertNull(database.categoryName(food))
            assertEquals(home, database.categoryOf(record))
            database.undoLast()
            assertEquals(food, database.categoryOf(record))

            val changedSince = assertIs<UndoPlan.Refused>(database.planUndo(made, TIME))
            assertEquals(UndoRefusal.NOTHING_LEFT, changedSince.reason)
            assertIs<LeftAlone.Category>(changedSince.left.single())

            database.save(database.undoRequest(renamed, TIME))
            assertEquals("Food", database.categoryName(food))
        }

    @Test
    fun `a category that payments have come to need stays`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            database.edit(Edit.CreateCategory("Food"))
            val made = database.changes().last()
            val food =
                database.read.categoriesQueries
                    .activeCategories()
                    .awaitAsList()
                    .single()
                    .id
            database.save(
                ImportRequest(time = TIME, decisions = listOf(RequestDecision.Categorise(database.records(), food))),
            )
            val plan = assertIs<UndoPlan.Refused>(database.planUndo(made, TIME))
            assertEquals(listOf<LeftAlone>(LeftAlone.CategoryInUse(food)), plan.left)
        }

    @Test
    fun `what a later change decided otherwise is left and said`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val record = database.records().single()
            database.describe(record, "Groceries")
            val first = database.changes().last()
            val decision =
                database.read.decisionsQueries
                    .decisionsOfChangeInForce(first)
                    .awaitAsList()
                    .single()
            database.describe(record, "Food")
            val second = database.changes().last()

            val plan = assertIs<UndoPlan.Refused>(database.planUndo(first, TIME))
            assertEquals(UndoRefusal.NOTHING_LEFT, plan.reason)
            assertEquals(listOf<LeftAlone>(LeftAlone.Decision(decision, second)), plan.left)

            database.undoLast()
            assertEquals("Groceries", database.description())
            database.undoLast()
            assertEquals("Food", database.description())
        }

    @Test
    fun `a merge that was undone is done again`() =
        changes { database ->
            val first = database.createEntity(EntityKind.ACCOUNT, "Current", TIME)
            val second = database.createEntity(EntityKind.ACCOUNT, "Everyday", TIME)
            database.edit(Edit.Merge(first, second))
            database.undoLast()
            assertEquals(2, database.entities(EntityKind.ACCOUNT).size)
            database.undoLast()
            assertEquals(listOf(second), database.entities(EntityKind.ACCOUNT).map { it.id })
        }

    @Test
    fun `what was added and removed since says by which change`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val added = database.changes().last()
            database.change(SourceChange.REMOVE)
            val removed = database.changes().last()
            val plan = assertIs<UndoPlan.Refused>(database.planUndo(added, TIME))
            assertEquals(UndoRefusal.REMOVED_SINCE, plan.reason)
            assertEquals(removed, assertIs<LeftAlone.Source>(plan.left.single()).since)
        }

    @Test
    fun `an erased source leaves how many there were`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val added = database.changes().last()
            database.change(SourceChange.REMOVE)
            val removed = database.changes().last()
            database.change(SourceChange.ERASE)
            val erasure = database.changes().last()

            assertEquals(listOf("ADDED" to 1L), database.erased(added))
            assertEquals(listOf("REMOVED" to 1L), database.erased(removed))
            assertEquals(listOf("ERASED" to 1L), database.erased(erasure))
            assertEquals(UndoRefusal.ERASED_SINCE, assertIs<UndoPlan.Refused>(database.planUndo(removed, TIME)).reason)
            assertEquals(UndoRefusal.ERASED, assertIs<UndoPlan.Refused>(database.planUndo(erasure, TIME)).reason)
        }

    @Test
    fun `the accounts that a change altered are kept`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Current", "Shop", "-10")), TIME))
            val current = database.account("Current")
            val shop = database.account("Shop")
            assertEquals(setOf(current, shop), database.accountsOf(database.changes().last()))
            database.describe(database.records().single(), "Groceries")
            assertEquals(setOf(current, shop), database.accountsOf(database.changes().last()))
            val market = database.createEntity(EntityKind.ACCOUNT, "Market", TIME)
            val line = database.lineIds(database.records().single()).last()
            database.save(
                ImportRequest(
                    time = TIME,
                    decisions = listOf(RequestDecision.CorrectAccount(line, AnswerAccount.Known(market))),
                ),
            )
            assertEquals(setOf(current, shop, market), database.accountsOf(database.changes().last()))
        }

    @Test
    fun `saving what is there already is no change`() =
        changes { database ->
            val account = database.createEntity(EntityKind.ACCOUNT, "Holiday fund", TIME)
            val before = database.changes()
            val request =
                ImportRequest(
                    time = TIME,
                    edits =
                        listOf(
                            Edit.Rename(account, "Holiday fund"),
                            Edit.AddFacts(account, listOf(TypedFact.Name("Holiday fund"))),
                        ),
                )
            database.save(request)
            assertEquals(before, database.changes())
        }

    private suspend fun LedgerDatabase.edit(edit: Edit) = save(ImportRequest(time = TIME, edits = listOf(edit)))

    private suspend fun LedgerDatabase.change(change: SourceChange) =
        save(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("Current") to change)))

    private suspend fun LedgerDatabase.describe(
        record: Long,
        description: String,
    ) = save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.CorrectDescription(record, description))))

    private suspend fun LedgerDatabase.description(): String =
        read.ledgerQueries
            .transaction(transactions().single())
            .awaitAsOne()
            .description

    private suspend fun LedgerDatabase.undoLast() = save(undoRequest(changes().last(), TIME))

    private suspend fun LedgerDatabase.categoryName(category: Long): String? =
        read.categoriesQueries
            .categoryById(category)
            .awaitAsOneOrNull()
            ?.name

    private suspend fun LedgerDatabase.categoryOf(record: Long): Long? =
        read.categoriesQueries
            .categoryOfTransaction(read.ledgerQueries.recordTransaction(record).awaitAsOne())
            .awaitAsOneOrNull()

    private suspend fun LedgerDatabase.erased(change: Long): List<Pair<String, Long>> =
        read.historyQueries
            .erasedOfChange(change)
            .awaitAsList()
            .map { it.action to it.sources }

    private suspend fun LedgerDatabase.accountsOf(change: Long): Set<Long> {
        val accounts = testReads.decisionReadsQueries.accountsOfChange(change).awaitAsList()
        assertTrue(accounts.isNotEmpty())
        return accounts.toSet()
    }
}
