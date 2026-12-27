package com.moneymanager.csvimporter

import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.importer.checkAllBalances

/** For tests, which know accounts by their names. */
internal suspend fun MoneyManagerDatabase.checkBalances(account: String): List<BalanceCheck> =
    checkAllBalances().filter { it.account == account }
