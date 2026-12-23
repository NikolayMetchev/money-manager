package com.moneymanager.pages.sources

import com.moneymanager.core.queries.SourceItem
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.core.queries.SourceList
import com.moneymanager.core.queries.SourceState
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.matchesQuery
import kotlinx.datetime.LocalDate

/** A source as a line of the list. */
data class SourceLine(
    val source: Long,
    val name: String,
    /** The days it covers, and what is wrong with it. */
    val about: String,
    val wrong: Boolean = false,
)

/** The sources that come from one place: a folder, a connection, or by hand. */
data class SourceGroup(
    val key: String,
    val title: String,
    val lines: List<SourceLine>,
    /** Open until a person closes it. */
    val open: Boolean = true,
    /** Files of a folder that couldn't be read, so aren't sources yet. */
    val waiting: List<Pair<String, String>> = emptyList(),
)

/** The list as it is shown: grouped by where each comes from, newest first. [query] narrows it by name. */
fun sourceGroups(
    list: SourceList,
    query: String = "",
): List<SourceGroup> {
    val [removed, there] =
        list.sources
            .filter { matchesQuery(query, it.name, *it.places.map { place -> place.path }.toTypedArray()) }
            .partition { it.state == SourceState.REMOVED }
    val folderNames = (there.flatMap { source -> source.places.map { it.folderName } } + list.waiting.map { it.folder }).distinct()
    val folders =
        folderNames.sorted().map { folder ->
            SourceGroup(
                "folder:$folder",
                folder,
                there.filter { source -> source.places.any { it.folderName == folder } }.map(::line),
                waiting =
                    list.waiting
                        .filter { it.folder == folder && matchesQuery(query, it.path) }
                        .map { it.path to it.reason },
            )
        }
    val alone = there.filter { it.places.isEmpty() }
    val connections =
        alone
            .filter { it.kind == SourceKind.DOWNLOAD }
            .groupBy { it.name }
            .entries
            .sortedBy { it.key }
            .map { [name, downloads] -> SourceGroup("connection:$name", name, downloads.map(::line)) }
    return folders + connections +
        listOf(
            SourceGroup("by hand", "Added by hand", alone.filter { it.kind == SourceKind.FILE }.map(::line)),
            SourceGroup("typed", "Typed by you", alone.filter { it.kind == SourceKind.TYPED }.map(::line), open = false),
            SourceGroup("removed", "Removed", removed.map(::line), open = false),
        ).filter { it.lines.isNotEmpty() }
}

/** What waits for a person before it is added. */
fun waitingCount(list: SourceList): Int = list.waiting.size + list.sources.count { it.state == SourceState.NOT_ADDED }

private fun line(source: SourceItem): SourceLine {
    val says =
        listOfNotNull(
            coveredDays(source.firstDate, source.lastDate),
            "Not added yet".takeIf { source.state == SourceState.NOT_ADDED },
            "${count(source.unread, "row")} unread".takeIf { source.unread > 0 },
        )
    return SourceLine(
        source.id,
        source.name,
        says.joinToString("  ·  "),
        wrong = source.state == SourceState.NOT_ADDED || source.unread > 0,
    )
}

/** Such as `1 June 2026 to 30 June 2026`, of two days. */
fun coveredText(
    from: LocalDate,
    to: LocalDate,
): String = coveredDays(from.toString(), to.toString()).orEmpty()

/** Such as `1 June 2026 to 30 June 2026`. Null if it says nothing of any day. */
fun coveredDays(
    first: String?,
    last: String?,
): String? {
    val from = first?.let(::day) ?: return null
    val to = last?.let(::day) ?: from
    return if (from == to) dateText(from) else "${dateText(from, withYear = from.year != to.year)} to ${dateText(to)}"
}

internal fun day(date: String): LocalDate = LocalDate.parse(date.take(DATE_LENGTH))

private const val DATE_LENGTH = 10

internal fun count(
    number: Long,
    what: String,
): String = "$number $what${if (number == 1L) "" else "s"}"

internal fun count(
    number: Int,
    what: String,
): String = count(number.toLong(), what)
