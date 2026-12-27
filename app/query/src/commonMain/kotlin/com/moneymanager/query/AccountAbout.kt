package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.accountLocationsInForce
import com.moneymanager.database.di.repositories
import com.moneymanager.database.feeAccountsInForce
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.Identifier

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

data class AboutOwner(
    val person: Long,
    val name: String,
    val said: Said,
)

data class AboutThrough(
    val pattern: String,
    val said: Said,
)

/** Any name the pattern fits is this account. [decision] is what `Withdraw` takes back. */
data class AboutPattern(
    val pattern: String,
    val decision: Long,
    /** When it was decided. */
    val at: String,
)

data class AboutInstitutionName(
    val institution: String,
    val name: String,
    val decision: Long,
    val at: String,
)

data class AboutMerge(
    val account: Long,
    val name: String,
    val decision: Long,
    /** When it was merged. */
    val at: String,
)

/** A linked account of a comparison source. */
data class AboutComparison(
    val comparison: String,
    val name: String,
)

data class LocationName(
    val id: Long,
    val name: String,
)

/** Everything about an account that isn't money, with who says it. */
data class AccountAbout(
    val id: Long,
    val name: String,
    /** A person chose the name it is shown by. */
    val nameChosen: Boolean,
    /** Other than [name]. */
    val names: List<AboutName>,
    /** Who says [name]. */
    val shownName: Said,
    val identifiers: List<AboutIdentifier>,
    val owners: List<AboutOwner>,
    val through: List<AboutThrough>,
    val patterns: List<AboutPattern>,
    val institutionNames: List<AboutInstitutionName>,
    val merged: List<AboutMerge>,
    val feeAccount: AccountName?,
    val location: LocationName?,
    val details: List<Identifier>,
    val comparisons: List<AboutComparison>,
)

internal suspend fun accountAbout(
    database: LedgerDatabase,
    account: Long,
): AccountAbout? {
    val merges =
        database.read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    val target = generateSequence(account) { merges[it] }.take(merges.size + 1).last()
    val members = listOf(target) + merges.keys.filter { generateSequence(it) { id -> merges[id] }.take(merges.size + 1).last() == target }
    val linked =
        database.read.queriesQueries
            .allAccountNames()
            .awaitAsList()
            .associate { it.id to it.name }
    val name = linked[target] ?: return null
    val queries = database.read.accountPagesQueries
    val facts = factsSaid(database, members)

    fun said(of: List<Long>): Said = facts.said(of)

    val names =
        queries
            .namesOfAccount(members)
            .awaitAsList()
            .groupBy { it.name_key }
            .values
            .map { rows -> AboutName(rows.first().name, said(rows.map { it.fact_id })) }
    val calendars =
        database.read.settingsQueries
            .holidayCalendars()
            .awaitAsList()
            .associate { it.id to it.name }
    val told = database.repositories.accounts.toldApart()
    return AccountAbout(
        target,
        name,
        queries.nameChosenForAccount(target).awaitAsOne(),
        names.filter { it.name != name },
        names.firstOrNull { it.name == name }?.said ?: Said(emptyList(), true),
        queries
            .identifierFactsOfAccount(members)
            .awaitAsList()
            .groupBy { it.type_name to it.identifier_value }
            .map { [key, rows] -> AboutIdentifier(key.first, key.second, said(rows.map { it.fact_id })) },
        queries
            .ownerFactsOfAccount(members)
            .awaitAsList()
            .groupBy { generateSequence(it.person_id) { id -> merges[id] }.take(merges.size + 1).last() }
            .map { [person, rows] -> AboutOwner(person, rows.first().person_name, said(rows.map { it.fact_id })) },
        queries
            .throughFactsOfAccount(members)
            .awaitAsList()
            .groupBy { it.pattern }
            .map { [pattern, rows] -> AboutThrough(pattern, said(rows.map { it.fact_id })) },
        queries.patternsOfAccount(members).awaitAsList().map(AboutPatternMapper::map),
        queries.institutionNamesOfAccount(members).awaitAsList().map(AboutInstitutionNameMapper::map),
        queries.mergesIntoAccount(members).awaitAsList().map(AboutMergeMapper::map),
        database.feeAccountsInForce()[target]?.let { AccountName(AccountKey.Linked(it), linked.getValue(it), told[it].orEmpty()) },
        database.accountLocationsInForce()[target]?.let { LocationName(it, calendars.getValue(it)) },
        database.read.attributesQueries
            .entityAttributes(target)
            .awaitAsList()
            .map(EntityAttributeMapper::map),
        queries.comparisonAccountsOfAccount(members).awaitAsList().map(AboutComparisonMapper::map),
    )
}
