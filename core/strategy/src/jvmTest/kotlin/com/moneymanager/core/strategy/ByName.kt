package com.moneymanager.core.strategy

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.BalanceCheck
import com.moneymanager.core.engine.checkAllBalances

/** For tests, which know accounts by their names. */
internal suspend fun MoneyManagerDatabase.checkBalances(account: String): List<BalanceCheck> =
    checkAllBalances().filter { it.account == account }
