package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase

private const val NUMBER_END = 4

private val MONTHS =
    listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

/** What could tell accounts of one name apart, the first that differs first (accounts.md, "Accounts with the same name"). */
private class Traits(
    number: String,
    owner: String,
    institution: String,
    since: String,
) {
    val all = listOf(number, owner, institution, since)
}

/**
 * What tells each account that shares its name with another from those others. An account that has the name alone isn't
 * in the answer. It is worked out here only, so that rows, pickers and commands say the same.
 */
internal suspend fun toldApart(database: MoneyManagerDatabase): Map<Long, String> {
    val queries = database.accountPagesQueries
    val names = queries.sharedAccountNames().awaitAsList()
    if (names.isEmpty()) return emptyMap()
    val merges =
        database.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    // Two that are one by a merge share a name only as the one that stays.
    val accounts =
        names
            .chunked(IN_LIMIT)
            .flatMap { queries.accountsNamed(it).awaitAsList() }
            .filter { it.id !in merges }
    val shared = accounts.groupBy { it.name }.filterValues { it.size > 1 }
    val ids = shared.values.flatten().map { it.id }
    if (ids.isEmpty()) return emptyMap()
    val parts = ids.chunked(IN_LIMIT)
    val numbers =
        parts
            .flatMap { queries.identifiersOfAccounts(it).awaitAsList() }
            .filter { it.shareable == 0L }
            .groupBy({ it.entity_id }, { "··" + it.identifier_value.filterNot(Char::isWhitespace).takeLast(NUMBER_END) })
    val owners = parts.flatMap { queries.ownersOfAccounts(it).awaitAsList() }.groupBy({ it.account_id }, { it.name })
    val institutions =
        parts.flatMap { queries.institutionsOfAccounts(it).awaitAsList() }.groupBy({ it.account_id }, { it.institution })
    val since =
        ids.associateWith {
            queries
                .activityOfAccount(it)
                .awaitAsList()
                .singleOrNull()
                ?.first_date
        }
    val traits =
        ids.associateWith { id ->
            Traits(
                numbers[id].orEmpty().firstOrNull().orEmpty(),
                owners[id].orEmpty().distinct().joinToString(" and "),
                institutions[id]
                    .orEmpty()
                    .firstOrNull()
                    ?.let { "at $it" }
                    .orEmpty(),
                since[id]?.let { "since ${spoken(it)}" }.orEmpty(),
            )
        }
    return shared.values
        .flatMap { group -> group.map { account -> account.id to told(traits.getValue(account.id), group.map { traits.getValue(it.id) }) } }
        .filter { it.second.isNotEmpty() }
        .toMap()
}

/** The first trait that none of the others has, else all of them. */
private fun told(
    mine: Traits,
    group: List<Traits>,
): String {
    mine.all.forEachIndexed { index, value ->
        if (value.isNotEmpty() && group.count { it.all[index] == value } == 1) return value
    }
    return mine.all.filter { it.isNotEmpty() }.joinToString(", ")
}

private fun spoken(date: String): String {
    val [year, month, day] = date.split('-')
    return "${day.toInt()} ${MONTHS[month.toInt() - 1]} $year"
}
