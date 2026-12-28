package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.sql.write.ledger.LedgerQueries
import com.moneymanager.tasks.step
import com.moneymanager.tasks.stepOf
import kotlin.random.Random

/**
 * A copy of a ledger to work on while the ledger itself goes on showing what is saved. What [recording] did to the copy
 * can then be done to the ledger, without working it out again.
 */
class LedgerCopy internal constructor(
    private val copy: Ledger,
    private val writesBefore: Long,
    private val markBefore: String,
) {
    val database: LedgerDatabase get() = copy.database

    /**
     * Runs [work] on the copy and keeps every statement it wrote, also those that it then rolled back. So a preview, which
     * rolls back, is recorded as well.
     */
    suspend fun <T> recording(work: suspend (LedgerDatabase) -> T): Recorded<T> {
        val writes = mutableListOf<Write>()
        copy.gate.journal = writes::add
        val result =
            try {
                work(copy.database)
            } finally {
                copy.gate.journal = null
            }
        return Recorded(result, RecordedWrites(writes, writesBefore, markBefore))
    }
}

class Recorded<T>(
    val result: T,
    val writes: RecordedWrites,
)

/** What was written to a copy, and how the ledger was when the copy was taken. */
class RecordedWrites internal constructor(
    internal val writes: List<Write>,
    internal val writesBefore: Long,
    internal val markBefore: String,
)

/** Takes a copy of this ledger, as it is now, for [block], and deletes it afterwards. */
suspend fun <T> Ledger.onCopy(block: suspend (LedgerCopy) -> T): T {
    // Read first: a write in between makes the copy look older than it is, which only asks for a fresh one.
    val written = gate.writes
    val mark = mark()
    val at = "$location$COPY_MARKER${Random.nextLong().toULong()}"
    try {
        step("Copying the database") { store.copy(this, at) }
        return store.open(at).use { block(LedgerCopy(it, written, mark)) }
    } finally {
        runCatchingCancellable { store.delete(at) }
    }
}

/**
 * Does to this ledger what [recorded] did to a copy of it, as one change. False, with nothing written, when anything was
 * written since the copy was taken: the statements name rows that may be others by now.
 */
suspend fun Ledger.write(recorded: RecordedWrites): Boolean =
    database.transactionWithResult {
        if (gate.writes != recorded.writesBefore || database.read.ledgerQueries
                .mark()
                .awaitAsOne() != recorded.markBefore
        ) {
            return@transactionWithResult false
        }
        for ([index, write] in recorded.writes.withIndex()) {
            stepOf("Saving", index, recorded.writes.size)
            val changed = gate.driver.execute(write.identifier, write.sql, write.parameters, write.binders).await()
            check(changed == write.changed) { "The database isn't the one that was previewed" }
        }
        // Tells whoever listens, which the statements above don't.
        LedgerQueries(gate.driver).renewMark()
        true
    }

internal const val COPY_MARKER = ".copy-"
