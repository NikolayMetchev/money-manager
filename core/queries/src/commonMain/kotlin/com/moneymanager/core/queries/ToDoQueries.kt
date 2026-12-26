package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.OpenGap
import com.moneymanager.core.engine.QuestionKind
import com.moneymanager.core.engine.QuestionRef
import com.moneymanager.core.engine.Suggestions
import com.moneymanager.core.engine.closedQuestions
import com.moneymanager.core.engine.openGaps
import com.moneymanager.core.engine.suggestions
import com.moneymanager.core.engine.unreadableQuestion
import com.moneymanager.core.model.SourceKey

/** A row of a file, or an item of a download, that couldn't be read. */
data class Unread(
    val source: Long,
    /** The file and row, or the address and path in the answer. */
    val place: String,
    val reason: String,
)

/** An unread row or item with the question that it is part of, so that a person can leave them out. */
private class UnreadOfSource(
    val unread: Unread,
    val question: QuestionRef,
)

data class SetAside(
    val record: Long,
    val source: Long,
    val date: String,
    val description: String,
    val reason: String,
    /** The oldest record of the event, the same for all of its records. */
    val event: Long,
)

data class ToDo(
    val gaps: List<OpenGap>,
    val setAside: List<SetAside>,
    val unread: List<Unread>,
)

/** The To do place: what does the app need from me? */
class ToDoQueries(
    private val database: MoneyManagerDatabase,
) {
    /** Up to [limit] of each kind of question, without the rows that a person left out. */
    suspend fun open(limit: Int): ToDo {
        val gaps = database.openGaps().take(limit)
        return database.transactionWithResult {
            val queries = database.queriesQueries
            val setAside =
                queries.setAsideList(limit.toLong()).awaitAsList().map {
                    SetAside(it.record_id, it.source_id, it.event_date, it.description, it.reason, it.event_record_id)
                }
            ToDo(gaps, setAside, unread(limit))
        }
    }

    private suspend fun unread(limit: Int): List<Unread> {
        val queries = database.queriesQueries
        val closed = database.closedQuestions()
        // What is left out takes no place among the first [limit], so with any of it all are read.
        val size = if (closed.any { it.kind == QuestionKind.UNREADABLE }) Long.MAX_VALUE else limit.toLong()
        val rows =
            queries.unreadRows(size).awaitAsList().map {
                Unread(it.source_id, "${it.name}, row ${it.row_number}", it.reason)
            }
        val items =
            queries.unreadItems(size).awaitAsList().map {
                Unread(it.source_id, "${it.url} ${it.path}", it.reason)
            }
        val keys = mutableMapOf<Long, SourceKey>()
        return (rows + items)
            .map { unread ->
                val key =
                    keys.getOrPut(unread.source) {
                        SourceKey(database.sourceLifecycleQueries.sourceKey(unread.source).awaitAsOne())
                    }
                UnreadOfSource(unread, unreadableQuestion(key, unread.reason))
            }.filterNot { it.question in closed }
            .map { it.unread }
            .take(limit)
    }

    /** "Are these one?", of records and of accounts. */
    suspend fun areTheseOne(): Suggestions = database.suggestions()
}
