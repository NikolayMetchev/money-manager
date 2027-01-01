package com.moneymanager.presenter.imports

import com.moneymanager.database.sourcePath
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.matchesQuery
import com.moneymanager.presenter.parts.momentText
import com.moneymanager.query.SourceItem
import com.moneymanager.query.SourceKind
import com.moneymanager.query.SourceList
import com.moneymanager.query.SourceState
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
    /** How many it holds, such as `312 files`. */
    val count: String = "",
    /** How it stands, such as `Up to date until 1 July`. */
    val standing: String = "",
    /** The folder that it is of, whose page its heading leads to. */
    val folder: Long? = null,
)

/** The list as it is shown: grouped by where each comes from, newest first, narrowed by [query] and [filter]. */
fun sourceGroups(
    list: SourceList,
    query: String = "",
    filter: SourceFilter = SourceFilter(),
): List<SourceGroup> {
    val [removed, there] = list.sources.filter { list.shows(it, query, filter) }.partition { it.state == SourceState.REMOVED }
    // A file that was never read is only known by its path, so most filters have nothing to say of it.
    val unreadFiles =
        list.waiting.filter {
            matchesQuery(query, it.path) && filter.copy(state = null) == SourceFilter() &&
                (filter.state == null || filter.state == ListState.NOT_ADDED)
        }
    val narrowed = query.isNotEmpty() || filter != SourceFilter()
    val folders =
        list.folders.sortedWith(compareBy({ it.name.lowercase() }, { it.id })).mapNotNull { folder ->
            val files = there.filter { source -> source.places.any { it.folder == folder.id } }
            val waiting =
                unreadFiles.filter { it.folderId == folder.id }.map { sourcePath(folder.localPath ?: folder.name, it.path) to it.reason }
            val where =
                when {
                    folder.driveId != null -> "on Google Drive"
                    list.installation != null && folder.installation != list.installation -> "on ${folder.device}"
                    else -> null
                }
            SourceGroup(
                "folder:${folder.id}",
                folder.name,
                files.map(::line),
                waiting = waiting,
                count = count(files.size + waiting.size, "file"),
                standing =
                    listOfNotNull(
                        where,
                        "${waiting.size} can't be read".takeIf { waiting.isNotEmpty() },
                        "${folder.skipped.size} left out".takeIf { folder.skipped.isNotEmpty() },
                    ).joinToString("  ·  "),
                folder = folder.id,
            ).takeUnless { narrowed && files.isEmpty() && waiting.isEmpty() }
        }
    val alone = there.filter { it.places.isEmpty() }
    val connections =
        alone
            .filter { it.kind == SourceKind.DOWNLOAD }
            .groupBy { it.name }
            .entries
            .sortedBy { it.key }
            .map { [name, downloads] ->
                val reached = downloads.mapNotNull { list.reaches[it.id] }.maxOrNull()
                SourceGroup(
                    "connection:$name",
                    name,
                    downloads.map(::line),
                    count = count(downloads.size, "download"),
                    standing = reached?.let { "Up to date until ${dateText(it)}" }.orEmpty(),
                )
            }

    fun group(
        key: String,
        title: String,
        sources: List<SourceItem>,
        what: String,
        open: Boolean = true,
    ) = SourceGroup(key, title, sources.map(::line), open, count = count(sources.size, what))

    val others =
        connections +
            listOf(
                group("by hand", "Added by hand", alone.filter { it.kind == SourceKind.FILE }, "file"),
                group("typed", "Typed by you", alone.filter { it.kind == SourceKind.TYPED }, "source", open = false),
                group("removed", "Removed", removed, "source", open = false),
            )
    return folders + others.filter { it.lines.isNotEmpty() }
}

/** What waits for a person before it is added. */
fun waitingCount(list: SourceList): Int = list.waiting.size + list.sources.count { it.state == SourceState.NOT_ADDED }

private fun line(source: SourceItem): SourceLine {
    val says =
        listOfNotNull(
            source.startedAt?.let { "Downloaded ${momentText(it)}" },
            coveredDays(source.firstDate, source.lastDate),
            "Not added yet".takeIf { source.state == SourceState.NOT_ADDED },
            "${count(source.unread, "row")} unread".takeIf { source.unread > 0 },
        )
    return SourceLine(
        source.id,
        source.displayName,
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
