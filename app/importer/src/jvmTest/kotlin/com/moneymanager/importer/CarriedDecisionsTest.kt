package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SourceChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A decision that a removal made again for another record is undone with the change that first made it. */
class CarriedDecisionsTest {
    @Test
    fun `undoing a correction takes back what a removal carried over`() =
        changes { database ->
            database.addCopies("Statement", "Current")
            database.describe("Groceries")
            val described = database.changes().last()
            database.change("Statement", SourceChange.REMOVE)
            assertEquals("Groceries", database.description())

            database.undo(described)
            assertEquals("Transfer", database.description())
            database.change("Statement", SourceChange.RESTORE)
            assertEquals("Transfer", database.description())
        }

    @Test
    fun `what was carried over is no later decision once the source is back`() =
        changes { database ->
            database.addCopies("Statement", "Current")
            database.describe("Groceries")
            val described = database.changes().last()
            database.change("Statement", SourceChange.REMOVE)
            database.change("Statement", SourceChange.RESTORE)

            val plan = assertIs<UndoPlan.Possible>(database.planUndo(described, TIME))
            assertEquals(emptyList(), plan.left)
            database.save(plan.request)
            assertEquals("Transfer", database.description())
        }

    @Test
    fun `a copy of a copy goes too and the whole can be done again and undone again`() =
        changes { database ->
            database.addCopies("Statement", "Export", "Current")
            database.describe("Groceries")
            val described = database.changes().last()
            database.change("Statement", SourceChange.REMOVE)
            database.change("Export", SourceChange.REMOVE)
            assertEquals("Groceries", database.description())

            database.undo(described)
            assertEquals("Transfer", database.description())
            database.undo(database.changes().last())
            assertEquals("Groceries", database.description())
            database.undo(database.changes().last())
            assertEquals("Transfer", database.description())
            database.change("Statement", SourceChange.RESTORE)
            database.change("Export", SourceChange.RESTORE)
            assertEquals("Transfer", database.description())
        }

    @Test
    fun `undoing the removal alone takes back only what it carried over`() =
        changes { database ->
            database.addCopies("Statement", "Current")
            database.describe("Groceries")
            val described = database.changes().last()
            database.change("Statement", SourceChange.REMOVE)

            database.undo(database.changes().last())
            assertEquals("Groceries", database.description())
            assertEquals(1, database.decisionsInForce())
            database.undo(described)
            assertEquals("Transfer", database.description())
        }

    @Test
    fun `a carried copy that was taken back and decided again still goes with the correction`() =
        changes { database ->
            database.addCopies("Statement", "Current")
            database.describe("Groceries")
            val described = database.changes().last()
            database.change("Statement", SourceChange.REMOVE)
            val copy =
                database.read.decisionsQueries
                    .decisionsOfChangeInForce(database.changes().last())
                    .awaitAsList()
                    .single()
            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Withdraw(copy))))
            database.undo(database.changes().last())

            database.undo(described)
            assertEquals("Transfer", database.description())
            assertEquals(0, database.decisionsInForce())
        }

    @Test
    fun `a correction made after the removal wins over the one before it`() =
        changes { database ->
            database.addCopies("Statement", "Current")
            database.describe("Groceries")
            val first = database.changes().last()
            database.change("Statement", SourceChange.REMOVE)
            database.describe("Food")
            val second = database.changes().last()

            val plan = assertIs<UndoPlan.Refused>(database.planUndo(first, TIME))
            assertEquals(second, assertIs<LeftAlone.Decision>(plan.left.single()).since)
            assertEquals("Food", database.description())
        }

    @Test
    fun `a removal does not bring back a correction that a later one replaced`() =
        changes { database ->
            database.addCopies("Statement", "Current")
            database.describe("Groceries")
            val first = database.changes().last()
            database.describe("Food", of = 1)
            val second = database.changes().last()
            database.change("Statement", SourceChange.REMOVE)
            assertEquals("Food", database.description())

            val plan = assertIs<UndoPlan.Refused>(database.planUndo(first, TIME))
            assertEquals(second, assertIs<LeftAlone.Decision>(plan.left.single()).since)
            database.undo(second)
            assertEquals("Groceries", database.description())
            database.change("Statement", SourceChange.RESTORE)
            assertEquals("Groceries", database.description())
        }

    @Test
    fun `a removal keeps the order of saying that it did not happen and that it did`() =
        changes { database ->
            database.addCopies("Statement", "Current")
            val record = database.recordShown()
            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Happened(record))))
            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Void(record, "Declined"))))
            assertEquals("Declined", database.voided())

            database.change("Statement", SourceChange.REMOVE)
            assertEquals("Declined", database.voided())
        }

    /** The same payment in a file for each of [sources], so that any of them keeps it. A correction goes to the first. */
    private suspend fun LedgerDatabase.addCopies(vararg sources: String) {
        for (name in sources) save(ImportRequest(listOf(copy(name)), TIME))
        assertEquals(1, transactions().size)
    }

    private fun copy(name: String): FileBatch {
        val file = file("Current", "Shop", "-10")
        return FileBatch(
            "$name.csv",
            file.rows,
            file.batch.copy(source = SourceKey(name)),
            name.encodeToByteArray(),
        )
    }

    /** Describes the payment by one of its records, the first unless said otherwise. */
    private suspend fun LedgerDatabase.describe(
        description: String,
        of: Int = 0,
    ) {
        val record =
            read.ledgerQueries
                .transactionRecords(transactions().single())
                .awaitAsList()[of]
                .id
        save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.CorrectDescription(record, description))))
    }

    private suspend fun LedgerDatabase.recordShown(): Long = recordIn(transactions().single())

    private suspend fun LedgerDatabase.description(): String =
        read.ledgerQueries
            .transaction(transactions().single())
            .awaitAsOne()
            .description

    private suspend fun LedgerDatabase.voided(): String? =
        read.ledgerQueries
            .transaction(transactions().single())
            .awaitAsOne()
            .void_reason

    private suspend fun LedgerDatabase.change(
        source: String,
        change: SourceChange,
    ) = save(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey(source) to change)))

    private suspend fun LedgerDatabase.undo(change: Long) = save(undoRequest(change, TIME))

    private suspend fun LedgerDatabase.decisionsInForce(): Int =
        read.decisionsQueries
            .descriptionsInForce()
            .awaitAsList()
            .size
}
