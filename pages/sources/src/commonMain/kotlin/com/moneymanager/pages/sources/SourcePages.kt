package com.moneymanager.pages.sources

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.addLocalFolder
import com.moneymanager.core.model.Device
import com.moneymanager.core.queries.CheckQueries
import com.moneymanager.core.queries.RowPosition
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.core.queries.SourceList
import com.moneymanager.core.queries.SourceOverview
import com.moneymanager.core.queries.SourceQueries
import com.moneymanager.core.queries.SourceRequest
import com.moneymanager.core.queries.SourceRowEntry
import com.moneymanager.core.queries.SourceState
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.parts.VerdictLine
import com.moneymanager.pages.parts.dateText
import kotlin.time.Instant

/** What the page of one source shows above its content. */
data class SourcePage(
    val overview: SourceOverview,
    val facts: List<String>,
    /** How much it gave. */
    val answer: String,
    val verdict: List<VerdictLine>,
    val history: List<SourceHistoryLine>,
)

/** A change to a source, which leads to the page of that change. */
data class SourceHistoryLine(
    val change: Long,
    val says: String,
)

/** A row of a file, as it is listed with what became of it. */
data class RowLine(
    val position: RowPosition,
    val number: String,
    /** Each value with the name of its column. */
    val values: List<Pair<String, String>>,
    val became: String,
    /** The payment it became, if it is one. */
    val transaction: Long?,
    val unread: Boolean,
)

/** The reading side of the Sources place. */
class SourcePages(
    private val database: MoneyManagerDatabase,
    private val device: () -> Device,
) {
    private val sources = SourceQueries(database)

    suspend fun list(): SourceList = sources.listing()

    suspend fun coverage(): CoverageData =
        CoverageData(
            sources.coverage(),
            CheckQueries(database).statementBalances(),
            SetupQueries(database).assets().associate { it.symbol to (it.decimals?.toInt() ?: 0) },
        )

    /** Null if it is gone, as when it was erased. */
    suspend fun source(id: Long): SourcePage? {
        val overview = sources.overview(id) ?: return null
        val source = overview.source
        val facts =
            listOfNotNull(
                source.strategy?.let { "Read with $it" },
                coveredDays(source.firstDate, source.lastDate),
                "Added ${date(source.addedAt)}${source.device?.let { ", on $it" }.orEmpty()}"
                    .takeIf { source.state != SourceState.NOT_ADDED },
            ) + source.places.map { "${it.folderName}/${it.path}" }
        val answer =
            when {
                source.state == SourceState.NOT_ADDED -> "Nothing of it is added"
                source.state == SourceState.REMOVED -> "It is removed, so nothing of it counts"
                overview.onlyHere == 0L -> "${count(overview.payments, "payment")}, all said by another source too"
                else -> "${count(overview.payments, "payment")}. ${overview.onlyHere} of them nobody else says"
            }
        return SourcePage(
            overview,
            facts,
            answer,
            verdict(overview),
            overview.history.map {
                SourceHistoryLine(it.change, "${ACTIONS[it.action] ?: it.action} on ${date(it.happenedAt)}, on ${it.device}")
            },
        )
    }

    private suspend fun verdict(overview: SourceOverview): List<VerdictLine> {
        val source = overview.source
        if (source.state != SourceState.IN_USE) {
            return listOf(VerdictLine(Standing.NOT_CHECKED, if (source.state == SourceState.REMOVED) "Removed" else "Not added yet"))
        }
        val rows =
            if (source.unread > 0) {
                VerdictLine(Standing.DIFFERS, "${count(source.unread, "row")} can't be read")
            } else {
                val what = if (source.kind == SourceKind.DOWNLOAD) "item" else "row"
                VerdictLine(Standing.AGREES, "Every $what was read")
            }
        val accounts = overview.accounts.map { it.name }.toSet()
        val checks = CheckQueries(database).statementBalances().filter { it.account in accounts }
        val balances =
            checks.map { check ->
                if (check.breaks.isEmpty()) {
                    VerdictLine(Standing.AGREES, "The balances of ${check.account} agree")
                } else {
                    VerdictLine(Standing.DIFFERS, "A balance of ${check.account} doesn't agree")
                }
            }
        return listOf(rows) + balances
    }

    /** The first [limit] rows of a file, in order. */
    suspend fun rows(
        source: Long,
        limit: Int,
    ): List<RowLine> {
        val rows = sources.rows(source, limit)
        val columns = rows.map { it.sheet }.distinct().associateWith { sources.columns(source, it) }
        // The heading names the columns, so it isn't a row to show.
        return rows.map { line(it, columns.getValue(it.sheet)) }.filterNot { row -> row.values.all { it.first == it.second } }
    }

    private fun line(
        row: SourceRowEntry,
        columns: Map<Long, String>,
    ): RowLine {
        val values =
            row.cellColumns.zip(row.cells).map { [column, value] ->
                columns[column].orEmpty().ifEmpty { "Column ${column + 1}" } to value
            }
        val transaction = row.outcomes.firstNotNullOfOrNull { it.transaction }
        val setAside = row.outcomes.firstNotNullOfOrNull { it.setAside }
        val became =
            when {
                row.error != null -> "It couldn't be read: ${row.error}"
                transaction != null -> "A payment"
                setAside != null -> "Not counted yet: $setAside"
                else -> "Nothing was made of it"
            }
        return RowLine(
            RowPosition(row.sheet, row.row),
            "${row.row + 1}",
            values,
            became,
            transaction,
            row.error != null,
        )
    }

    /** What a download asked and was answered. */
    suspend fun requests(source: Long): List<SourceRequest> = sources.requests(source)

    /** Adds a folder of this device to look through. */
    suspend fun addFolder(path: String) {
        val name = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
        database.addLocalFolder(name.ifEmpty { path }, path, device())
    }

    private fun date(moment: String): String = dateText(day(Instant.parse(moment).toString()))
}

private val ACTIONS =
    mapOf("ADDED" to "Added", "READ_AGAIN" to "Read again", "REMOVED" to "Removed", "RESTORED" to "Restored")
