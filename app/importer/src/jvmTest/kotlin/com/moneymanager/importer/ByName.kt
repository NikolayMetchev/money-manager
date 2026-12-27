package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.importengineapi.BalanceCheck

/** For tests, which know accounts by their names. */
internal suspend fun LedgerDatabase.checkBalances(account: String): List<BalanceCheck> = checkAllBalances().filter { it.account == account }

internal suspend fun LedgerDatabase.accountWorth(account: String): List<AccountWorth> =
    accountWorth(
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .first { it.name == account }
            .id,
    )
