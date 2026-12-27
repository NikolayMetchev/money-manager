package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.importengineapi.BalanceCheck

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
