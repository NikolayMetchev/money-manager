package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** For tests, which know accounts by their names. */
internal suspend fun MoneyManagerDatabase.checkBalances(account: String): List<BalanceCheck> =
    checkAllBalances().filter { it.account == account }

internal suspend fun MoneyManagerDatabase.accountWorth(account: String): List<AccountWorth> =
    accountWorth(
        entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .first { it.name == account }
            .id,
    )
