package com.moneymanager.pages.sources

import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.queries.SourceItem
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.core.queries.SourceList
import com.moneymanager.core.queries.SourceState
import com.moneymanager.pages.frame.Remembered
import com.moneymanager.pages.parts.matchesQuery
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** What sort of thing a source is, as a person tells them apart. */
@Serializable
enum class SourceType(
    val title: String,
) {
    CSV("CSV"),
    EXCEL("Excel"),
    QIF("QIF"),
    OFX("OFX"),
    PDF("PDF"),
    DATABASE("Databases"),
    OTHER("Other files"),
    DOWNLOAD("Downloads"),
    TYPED("Typed"),
}

/** What a list of sources can be narrowed to by how far a source got. */
@Serializable
enum class ListState(
    val title: String,
) {
    IN_USE("In use"),
    NOT_ADDED("Not added"),
    REMOVED("Removed"),
    UNREAD("With unread rows"),
    COMPARED("Only compared"),
}

/** Everything that narrows the list but the words searched for. A null narrows nothing. */
@Serializable
data class SourceFilter(
    /** Any of these kinds; of every kind if empty. */
    val types: Set<SourceType> = emptySet(),
    /** Read by any of these strategies, where the empty name is for none. Any if empty. */
    val strategies: Set<String> = emptySet(),
    val account: Long? = null,
    val owner: Long? = null,
    /** Only those that say something of a day from [from] to [to], and those that were never added, which have no days. */
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val state: ListState? = null,
) {
    /** Without what names something that isn't there any more. */
    fun stillIn(list: SourceList): SourceFilter =
        copy(
            strategies = strategies.filterTo(mutableSetOf()) { it.isEmpty() || list.sources.any { source -> source.strategy == it } },
            account = account?.takeIf { id -> list.accounts.any { it.id == id } },
            owner = owner?.takeIf { it in list.people },
        )
}

/** The filters that this device keeps for each database. */
val SOURCE_FILTER = Remembered("sources", SourceFilter.serializer(), SourceFilter())

fun sourceType(source: SourceItem): SourceType =
    when (source.kind) {
        SourceKind.DOWNLOAD -> SourceType.DOWNLOAD
        SourceKind.TYPED, SourceKind.CATALOGUE -> SourceType.TYPED
        SourceKind.FILE -> typeOfFile(source.name)
    }

private fun typeOfFile(name: String): SourceType =
    when (name.substringAfterLast('.', "").lowercase()) {
        "csv", "tsv", "txt" -> SourceType.CSV
        "xls", "xlsx" -> SourceType.EXCEL
        "qif" -> SourceType.QIF
        "ofx", "qfx" -> SourceType.OFX
        "pdf" -> SourceType.PDF
        "db", "sqlite", "sqlite3", "gnucash" -> SourceType.DATABASE
        else -> SourceType.OTHER
    }

/** Whether [source] is one that [query] and [filter] ask for. */
internal fun SourceList.shows(
    source: SourceItem,
    query: String,
    filter: SourceFilter,
): Boolean =
    matchesQuery(query, source.name, *source.places.map { it.path }.toTypedArray()) &&
        (filter.types.isEmpty() || sourceType(source) in filter.types) &&
        (filter.strategies.isEmpty() || source.strategy.orEmpty() in filter.strategies) &&
        (filter.account == null || filter.account in source.accounts) &&
        (filter.owner == null || accounts.any { it.id in source.accounts && filter.owner in it.owners }) &&
        coversSome(source, filter.from, filter.to) &&
        when (filter.state) {
            null -> true
            ListState.IN_USE -> source.state == SourceState.IN_USE
            ListState.NOT_ADDED -> source.state == SourceState.NOT_ADDED
            ListState.REMOVED -> source.state == SourceState.REMOVED
            ListState.UNREAD -> source.unread > 0
            ListState.COMPARED -> source.comparison != null
        }

private fun coversSome(
    source: SourceItem,
    from: LocalDate?,
    to: LocalDate?,
): Boolean {
    if ((from == null && to == null) || source.state == SourceState.NOT_ADDED) return true
    val first = source.firstDate?.let(::day) ?: return false
    val last = source.lastDate?.let(::day) ?: first
    return (from == null || last >= from) && (to == null || first <= to)
}

/** What can be done with several sources that were chosen together. */
data class ChosenSources(
    val count: Int,
    val readAgain: Set<SourceKey>,
    val remove: Set<SourceKey>,
    val restore: Set<SourceKey>,
    /** Those that can be saved as files. */
    val export: List<Long> = emptyList(),
)

fun chosenSources(
    list: SourceList,
    chosen: Set<Long>,
): ChosenSources {
    val there = list.sources.filter { it.id in chosen }

    fun keys(which: (SourceItem) -> Boolean) = there.filter(which).mapTo(mutableSetOf()) { it.key }
    return ChosenSources(
        there.size,
        keys { it.state != SourceState.REMOVED && it.kind != SourceKind.TYPED },
        keys { it.state == SourceState.IN_USE },
        keys { it.state == SourceState.REMOVED },
        there.filter { it.kind == SourceKind.FILE || it.kind == SourceKind.DOWNLOAD }.map { it.id },
    )
}
