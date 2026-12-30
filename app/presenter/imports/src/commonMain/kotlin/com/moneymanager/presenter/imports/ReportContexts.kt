package com.moneymanager.presenter.imports

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.query.SourceQueries

/** What a report's words need from [database]. */
suspend fun reportContext(database: LedgerDatabase): ReportContext {
    val accounts =
        database.repositories.accounts
            .snapshot()
            .accounts
    val assets = database.repositories.assets.assets()
    val sources = SourceQueries(database).listing().sources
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
        sourceIds = sources.associate { it.key to it.id },
        sourceNames = sources.associate { it.key to it.displayName },
    )
}
