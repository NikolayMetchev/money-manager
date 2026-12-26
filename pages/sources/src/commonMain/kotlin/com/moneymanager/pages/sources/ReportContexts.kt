package com.moneymanager.pages.sources

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.SourceQueries

/** What a report's words need from [database]. */
suspend fun reportContext(database: MoneyManagerDatabase): ReportContext {
    val accounts = AccountQueries(database).snapshot().accounts
    val assets = SetupQueries(database).assets()
    return ReportContext(
        decimals =
            assets
                .flatMap { asset ->
                    asset.decimals?.let { listOf(asset.symbol to it.toInt(), asset.name to it.toInt()) }.orEmpty()
                }.toMap(),
        codes = assets.associate { it.id to it.symbol },
        accounts =
            accounts
                .filter { it.own }
                .mapNotNull { entry ->
                    (entry.account.key as? AccountKey.Linked)?.let { it.id to entry.account.name }
                }.sortedBy { it.second.lowercase() },
        accountNames =
            accounts
                .mapNotNull { entry ->
                    (entry.account.key as? AccountKey.Linked)?.let { it.id to entry.account.name }
                }.toMap(),
        sourceIds =
            SourceQueries(database)
                .listing()
                .sources
                .associate { it.key to it.id },
    )
}
