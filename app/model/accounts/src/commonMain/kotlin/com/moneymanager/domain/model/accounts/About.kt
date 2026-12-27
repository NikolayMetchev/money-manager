package com.moneymanager.domain.model.accounts

/** Who says a fact: files and connections by name, and whether a person typed it too. */
data class Said(
    val sources: List<String>,
    val byYou: Boolean,
    /** One for each source that says it, newest first. */
    val givers: List<Giver> = emptyList(),
)

/** A source that says a fact, with the [fact] to open its place with. */
data class Giver(
    val fact: Long,
    val source: Long,
    /** The file's name or the connection's; empty for what a person typed, or what has been erased. */
    val name: String,
    /** When the source was made. */
    val at: String,
    val typed: Boolean,
    /** It says where it was read: in a cell or at a path. */
    val placed: Boolean,
)

data class AboutName(
    val name: String,
    val said: Said,
)

data class AboutIdentifier(
    val type: String,
    val value: String,
    val said: Said,
)

data class AboutMerge(
    val account: Long,
    val name: String,
    val decision: Long,
    /** When it was merged. */
    val at: String,
)

/** The sources of the facts of some entities, to say who says each. */
class FactsSaid(
    private val givers: Map<Long, List<Giver>>,
) {
    fun said(facts: List<Long>): Said {
        val rows = facts.flatMap { givers[it].orEmpty() }
        return Said(
            rows
                .filter { !it.typed }
                .map { it.name }
                .filter { it.isNotEmpty() }
                .distinct(),
            rows.any { it.typed },
            // A source that says it in several records is one, opened where it says where.
            rows
                .sortedByDescending { it.placed }
                .distinctBy { it.source }
                .sortedWith(compareByDescending<Giver> { it.at }.thenByDescending { it.source }),
        )
    }
}
