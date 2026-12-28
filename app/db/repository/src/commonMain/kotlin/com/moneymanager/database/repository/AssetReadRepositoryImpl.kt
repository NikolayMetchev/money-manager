package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.accounts.AboutIdentifier
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.setup.AssetDetail
import com.moneymanager.domain.model.setup.AssetEntry
import com.moneymanager.domain.model.setup.AssetHeld
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AssetReadRepository

class AssetReadRepositoryImpl(
    private val database: LedgerDatabase,
    private val accounts: AccountReadRepository,
) : AssetReadRepository {
    override suspend fun assetsHeld(): List<AssetHeld> =
        database.transactionWithResult {
            val merged = accounts.merges().keys
            val own =
                accounts
                    .snapshot()
                    .accounts
                    .filter { it.own }
            val held =
                own
                    .flatMap { it.balances }
                    .groupingBy { it.asset.key }
                    .fold(BigDecimal.ZERO) { total, amount -> total + amount.value }
            assets()
                .filter { it.id !in merged }
                .map { AssetHeld(it, held[AssetKey.Linked(it.id)] ?: BigDecimal.ZERO) }
        }

    override suspend fun asset(id: Long): AssetDetail? = database.transactionWithResult { detail(id) }

    override suspend fun assets(): List<AssetEntry> =
        database.transactionWithResult {
            val identifiers =
                database.read.queriesQueries.everyIdentifier().awaitAsList().groupBy(
                    { it.entity_id },
                    EveryIdentifierMapper::map,
                )
            database.read.queriesQueries.everyAsset().awaitAsList().map {
                AssetEntry(
                    it.id,
                    it.symbol,
                    it.name,
                    it.kind.ifEmpty { null },
                    it.decimals.takeIf { decimals -> decimals >= 0 },
                    identifiers[it.id].orEmpty().distinct(),
                )
            }
        }

    private suspend fun detail(id: Long): AssetDetail? {
        val members = members(accounts, id)
        val asset = assets().firstOrNull { it.id == members.target } ?: return null
        val key = AssetKey.Linked(members.target)
        val holdings =
            accounts
                .snapshot()
                .accounts
                .filter { it.own }
                .mapNotNull { entry ->
                    entry.balances
                        .filter { it.asset.key == key }
                        .takeIf { it.isNotEmpty() }
                        ?.let { entry.copy(balances = it) }
                }
        val [shownName, names] = names(database, members, asset.name)
        return AssetDetail(
            members.target,
            asset.symbol,
            asset.name,
            asset.kind,
            asset.decimals,
            shownName,
            names,
            codes(database, members),
            holdings,
            details(database, members.target),
            merged(database, members),
            deletable(database, members.target),
        )
    }

    private suspend fun codes(
        database: LedgerDatabase,
        members: Members,
    ): List<AboutIdentifier> =
        database.read.accountPagesQueries
            .identifierFactsOfAccount(members.all)
            .awaitAsList()
            .groupBy { it.type_name to it.identifier_value }
            .map { [key, rows] -> AboutIdentifier(key.first, key.second, members.said(rows.map { it.fact_id })) }
}
