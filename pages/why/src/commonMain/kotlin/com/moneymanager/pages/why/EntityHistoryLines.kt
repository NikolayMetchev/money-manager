package com.moneymanager.pages.why

import com.moneymanager.core.queries.EntityFactChange
import com.moneymanager.core.queries.EntityHistory
import com.moneymanager.core.queries.EntityHistoryEntry
import com.moneymanager.core.queries.HistoryEntry

/** The facts that an entity has one of, so that taking one away and adding another is a change of it. */
private val ONE_OF =
    mapOf(
        "SHOWN_NAME" to "Shown as",
        "ATTRIBUTE" to "",
        "FEE_ACCOUNT" to "Fees go to",
        "LOCATION" to "Location",
        "SHOWN_SYMBOL" to "Shown as",
        "ASSET_KIND" to "Kind",
        "DECIMALS" to "Decimals",
    )

/** A change of an account, a person or an asset, in the words of its History. */
internal fun entityHistoryLines(history: EntityHistory): List<HistoryLine> =
    history.entries.map { entry ->
        // What caused it and whether it can be undone are said as for a payment.
        val line = historyLine(HistoryEntry(entry.cause, entry.made, emptyList(), null))
        line.copy(differences = differences(entry, history.entities))
    }

private fun differences(
    entry: EntityHistoryEntry,
    members: Set<Long>,
): List<String> {
    val said = mutableListOf<String>()
    // Of what there is one of, what went and what came are one line.
    val [single, other] = entry.facts.partition { it.fact in ONE_OF && it.entity in members }
    single.groupBy { Triple(it.entity, it.fact, it.label) }.values.forEach { facts ->
        val name = ONE_OF.getValue(facts.first().fact).ifEmpty { facts.first().label }
        val old = facts.firstOrNull { !it.added }?.let(::value)
        val new = facts.firstOrNull { it.added }?.let(::value)
        said +=
            when {
                old == null -> "$name: ${new.orEmpty()}"
                new == null -> "$name removed: $old"
                else -> "$name  $old → $new"
            }
    }
    said += other.map { sentence(it, members) }
    return said.distinct()
}

private fun value(fact: EntityFactChange): String =
    when (fact.fact) {
        "FEE_ACCOUNT", "LOCATION" -> fact.valueName
        "ASSET_KIND" -> fact.value.lowercase()
        else -> fact.value
    }

private fun sentence(
    fact: EntityFactChange,
    members: Set<Long>,
): String {
    val own = fact.entity in members
    val added = fact.added
    return when (fact.fact) {
        // An owner is kept with the account, and is part of the history of the person too.
        "OWNER" -> {
            owner(fact, own)
        }

        "NOT_OWNER" -> {
            val whose = if (own) fact.valueName else fact.entityName
            val said = if (own) "as owner" else "as theirs"
            if (added) "$whose refused $said" else "$whose allowed again $said"
        }

        "MERGED_INTO" -> {
            merged(fact, members)
        }

        "FEE_ACCOUNT" -> {
            if (added) "Fees of ${fact.entityName} go to it" else "Fees of ${fact.entityName} no longer go to it"
        }

        "FAVOURITE" -> {
            if (added) "Made a favourite" else "No longer a favourite"
        }

        "NOT_NAME" -> {
            if (added) "Name refused: ${fact.value}" else "Name allowed again: ${fact.value}"
        }

        "NOT_IDENTIFIER" -> {
            if (added) "${fact.label} refused: ${fact.value}" else "${fact.label} allowed again: ${fact.value}"
        }

        "NOT_THROUGH" -> {
            if (added) "Refused: money going through when it says ${fact.value}" else "Allowed again: ${fact.value}"
        }

        else -> {
            "${called(fact)} ${if (added) "added" else "removed"}: ${fact.value}"
        }
    }
}

/** What a fact that is only added and removed is called. */
private fun called(fact: EntityFactChange): String =
    when (fact.fact) {
        "NAME" -> "Name"
        "PATTERN" -> "Any name like"
        "INSTITUTION_NAME" -> "Name at an institution"
        "THROUGH" -> "Money goes through it when it says"
        else -> fact.label
    }

private fun owner(
    fact: EntityFactChange,
    own: Boolean,
): String {
    val done = if (fact.added) "added" else "removed"
    return if (own) "Owner $done: ${fact.valueName}" else "Owner of ${fact.entityName} $done"
}

private fun merged(
    fact: EntityFactChange,
    members: Set<Long>,
): String {
    val from = fact.entityName
    val into = fact.valueName
    return when {
        fact.value.toLongOrNull() !in members -> if (fact.added) "Merged into $into" else "No longer merged into $into"
        fact.added -> "$from was merged into it"
        else -> "$from was separated from it again"
    }
}
