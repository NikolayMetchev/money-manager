package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.database.mapper.AssetRowMapper
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.reconciliation.LegTransactionKind
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.ReconciliationReadRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

private const val ACCOUNT_ID_BINDINGS_PER_QUERY = 4

class ReconciliationReadRepositoryImpl(
    database: MoneyManagerDatabase,
    private val csvImportStrategyRepository: CsvImportStrategyReadRepository,
    private val coroutineContext: CoroutineContext = Dispatchers.Default,
) : ReconciliationReadRepository {
    private val queries = database.reconciliationSelectQueries

    override fun getSources(): Flow<List<ReconciliationSource>> =
        combine(
            csvImportStrategyRepository.getAllStrategies(),
            queries.selectAppliedSqliteStrategyIds().asFlow().mapToList(coroutineContext),
        ) { strategies, appliedSqliteStrategyIds ->
            val applied = appliedSqliteStrategyIds.toSet()
            strategies
                .asSequence()
                .filter { it.config.sqliteQuery == null || it.id.id.toString() in applied }
                .mapNotNull { strategy -> strategy.config.reconciliation?.let { it to strategy.name } }
                .groupBy { it.first.sourceName }
                .map { [source, entries] ->
                    ReconciliationSource(
                        name = source,
                        strategyNames = entries.map { it.second }.sorted(),
                        linkableAccountPrefix = entries.firstNotNullOfOrNull { it.first.linkableAccountPrefix },
                    )
                }.sortedBy { it.name }
        }

    override fun getShadowAccounts(): Flow<List<ShadowAccount>> =
        queries
            .selectShadowAccounts()
            .asFlow()
            .mapToList(coroutineContext)
            .map { rows ->
                rows.map {
                    ShadowAccount(
                        AccountId(it.id),
                        it.name,
                        it.source_name,
                        autoLinkDeclined = it.auto_link_declined == 1L,
                        feeAccountFor = it.fee_account_for?.toLongOrNull()?.let(::AccountId),
                    )
                }
            }

    override fun getLinks(): Flow<List<ReconciliationLink>> =
        queries
            .selectLinks()
            .asFlow()
            .mapToList(coroutineContext)
            .map { rows -> rows.map { ReconciliationLink(AccountId(it.shadow_account_id), AccountId(it.real_account_id)) } }

    override suspend fun getLegs(accountIds: Collection<AccountId>): List<ReconciliationLeg> {
        if (accountIds.isEmpty()) return emptyList()
        return withContext(coroutineContext) {
            // Each id is bound four times (one per UNION branch), so chunk to stay under the variable limit.
            queryInChunks(accountIds.map { it.id }, MAX_IDS_PER_QUERY / ACCOUNT_ID_BINDINGS_PER_QUERY) { chunk ->
                queries.selectLegsForAccounts(chunk).awaitAsList()
            }.sortedWith(compareBy({ it.timestamp }, { it.id }))
                .map { row ->
                    val asset =
                        AssetRowMapper.buildAsset(
                            row.asset_id,
                            row.asset_code,
                            row.asset_name,
                            row.asset_scale_factor,
                            row.asset_fraction_digits,
                            row.asset_kind,
                        )
                    val magnitude = BigInteger(row.amount)
                    ReconciliationLeg(
                        transactionId = row.id,
                        kind = if (row.is_trade == 1L) LegTransactionKind.TRADE else LegTransactionKind.TRANSFER,
                        timestamp = Instant.fromEpochMilliseconds(row.timestamp),
                        description = row.description,
                        accountId = AccountId(row.account_id),
                        counterpartyAccountId = row.counterparty_account_id?.let(::AccountId),
                        amount = Money(if (row.sign < 0) -magnitude else magnitude, asset),
                        excludedReason = if (row.is_excluded) row.excluded_reason.orEmpty() else null,
                        movementKey = row.movement_key,
                        matchIds =
                            row.match_ids
                                .split(',')
                                .filter { it.isNotEmpty() }
                                .mapTo(mutableSetOf()) { it.toLong() },
                    )
                }.toList()
        }
    }
}
