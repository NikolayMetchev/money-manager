package com.moneymanager.presenter.imports

import com.moneymanager.csvimporter.Nearness
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.presenter.strategy.inWords

/** How near a file is to a strategy, in words. */
data class NearLine(
    val strategy: String,
    val says: String,
    /** The file only has columns that the strategy doesn't know, so allowing them is all it takes. */
    val onlyNewColumns: Boolean = false,
)

/** What the page of a file that isn't added says, and what can be done about it. */
data class UnreadFile(
    /** Why it isn't added, or that a strategy reads it now. */
    val says: String,
    /** Whether a strategy reads it as it is, so it only has to be added. */
    val readable: Boolean,
    /** Whether a strategy fits it, so adding it says what else is needed, such as which account it is for. */
    val fits: Boolean,
    /** The nearest strategies, the nearest first. Empty if it is read, or near none. */
    val near: List<NearLine>,
    /** The strategies for files of its kind, to choose one to read it as. */
    val readAs: List<String>,
    /** The name of the strategy that would be made from it. */
    val newName: String,
)

/** A file that a strategy reads and that isn't added: "Santander (CSV) can read 3 files that aren't added". */
data class NowRead(
    val strategy: String,
    val sources: Set<SourceKey>,
) {
    val says: String get() = "$strategy can read ${count(sources.size, "file")} that ${if (sources.size == 1) "isn't" else "aren't"} added"
}

/** More missing columns than this are counted rather than named. */
private const val MOST_NAMED = 3

fun nearLine(near: Nearness): NearLine {
    val table =
        near.strategy.recognise
            ?.tables
            .orEmpty()
            .isNotEmpty()
    val what = if (table) "table" else "column"
    val missing =
        when {
            near.missing.isEmpty() -> null
            near.missing.size <= MOST_NAMED -> "has no $what${if (near.missing.size == 1) "" else "s"} ${named(near.missing)}"
            else -> "${near.missing.size} of its ${near.needed} ${what}s are missing"
        }
    val unknown =
        when {
            near.unknown.isEmpty() -> null
            near.unknown.size <= MOST_NAMED -> "doesn't know the column${if (near.unknown.size == 1) "" else "s"} ${named(near.unknown)}"
            else -> "doesn't know ${near.unknown.size} of its columns"
        }
    // A condition on a file that lacks columns mostly fails for that alone, so it is only said of one that has them all.
    val failed =
        near.failed
            .takeIf { it.isNotEmpty() && near.missing.isEmpty() }
            ?.let { "no row where ${it.joinToString(" and ") { one -> one.inWords() }}" }
    return NearLine(
        near.strategy.name,
        listOfNotNull(missing, unknown, failed).joinToString("; ").ifEmpty { "nearly fits" },
        near.onlyNewColumns,
    )
}

private fun named(names: List<String>): String {
    val quoted = names.map { "\"$it\"" }
    return if (quoted.size == 1) quoted.single() else "${quoted.dropLast(1).joinToString(", ")} and ${quoted.last()}"
}
