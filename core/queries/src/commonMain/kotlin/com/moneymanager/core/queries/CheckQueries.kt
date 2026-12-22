package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.AccountWorth
import com.moneymanager.core.engine.BalanceCheck
import com.moneymanager.core.engine.ComparisonReport
import com.moneymanager.core.engine.TotalCheck
import com.moneymanager.core.engine.accountWorth
import com.moneymanager.core.engine.checkAllBalances
import com.moneymanager.core.engine.checkBalances
import com.moneymanager.core.engine.checkTotals
import com.moneymanager.core.engine.compare

/**
 * The Checks place: does it all agree with what others say? The working out is the engine's; accounts are named here as
 * legs name them.
 */
class CheckQueries(
    private val database: MoneyManagerDatabase,
) {
    suspend fun statementBalances(): List<BalanceCheck> = database.checkAllBalances()

    /** For an account's own page. */
    suspend fun statementBalances(account: String): List<BalanceCheck> = database.checkBalances(account)

    suspend fun worth(account: String): List<AccountWorth> = database.accountWorth(account)

    suspend fun comparisons(): List<String> =
        database.reconciliationQueries
            .allComparisons()
            .awaitAsList()
            .map { it.name }

    suspend fun comparison(name: String): ComparisonReport = database.compare(name)

    suspend fun totals(
        subject: String,
        figure: String,
    ): TotalCheck = database.checkTotals(subject, figure)
}
