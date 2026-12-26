package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.OpenGap
import com.moneymanager.core.engine.Suggestions
import com.moneymanager.core.engine.openGaps
import com.moneymanager.core.engine.suggestions

/** A row of a file, or an item of a download, that couldn't be read. */
data class Unread(
    val source: Long,
    /** The file and row, or the address and path in the answer. */
    val place: String,
    val reason: String,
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
    /** Up to [limit] of each kind of question. */
    suspend fun open(limit: Int): ToDo {
        val gaps = database.openGaps().take(limit)
        return database.transactionWithResult {
            val queries = database.queriesQueries
            val setAside =
                queries.setAsideList(limit.toLong()).awaitAsList().map {
                    SetAside(it.record_id, it.source_id, it.event_date, it.description, it.reason, it.event_record_id)
                }
            val rows =
                queries.unreadRows(limit.toLong()).awaitAsList().map {
                    Unread(it.source_id, "${it.name}, row ${it.row_number}", it.reason)
                }
            val items =
                queries.unreadItems(limit.toLong()).awaitAsList().map {
                    Unread(it.source_id, "${it.url} ${it.path}", it.reason)
                }
            ToDo(gaps, setAside, (rows + items).take(limit))
        }
    }

    /** "Are these one?", of records and of accounts. */
    suspend fun areTheseOne(): Suggestions = database.suggestions()
}
