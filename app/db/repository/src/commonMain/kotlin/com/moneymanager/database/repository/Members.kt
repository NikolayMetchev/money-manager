package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.accounts.AboutMerge
import com.moneymanager.domain.model.accounts.AboutName
import com.moneymanager.domain.model.accounts.FactsSaid
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.domain.model.accounts.Said
import com.moneymanager.domain.model.accounts.survivor
import com.moneymanager.domain.repository.AccountReadRepository

/** An entity as it is after merges, with those merged into it, and what is said of its names and codes. */
internal class Members(
    val target: Long,
    val all: List<Long>,
    private val facts: FactsSaid,
) {
    fun said(of: List<Long>): Said = facts.said(of)
}

internal suspend fun members(
    accounts: AccountReadRepository,
    entity: Long,
): Members {
    val merges = accounts.merges()
    val target = survivor(entity, merges)
    val all = listOf(target) + merges.keys.filter { survivor(it, merges) == target }
    return Members(target, all, accounts.factsSaid(all))
}

/** The name it is shown by with who says it, and the other names. */
internal suspend fun names(
    database: LedgerDatabase,
    members: Members,
    shown: String,
): Pair<Said, List<AboutName>> {
    val names =
        database.read.accountPagesQueries
            .namesOfAccount(members.all)
            .awaitAsList()
            .groupBy { it.name_key }
            .values
            .map { rows -> AboutName(rows.first().name, members.said(rows.map { it.fact_id })) }
    return (names.firstOrNull { it.name == shown }?.said ?: Said(emptyList(), true)) to names.filter { it.name != shown }
}

internal suspend fun merged(
    database: LedgerDatabase,
    members: Members,
): List<AboutMerge> =
    database.read.accountPagesQueries
        .mergesIntoAccount(members.all)
        .awaitAsList()
        .map(AboutMergeMapper::map)

internal suspend fun details(
    database: LedgerDatabase,
    entity: Long,
): List<Identifier> =
    database.read.attributesQueries
        .entityAttributes(entity)
        .awaitAsList()
        .map(EntityAttributeMapper::map)

internal suspend fun deletable(
    database: LedgerDatabase,
    entity: Long,
): Boolean =
    database.read.entitiesQueries
        .sourceRecordsAbout(entity)
        .awaitAsOne() == 0L &&
        database.read.entitiesQueries
            .entityUses(entity)
            .awaitAsOne() == 0L
