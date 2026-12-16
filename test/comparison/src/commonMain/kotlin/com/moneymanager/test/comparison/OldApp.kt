package com.moneymanager.test.comparison

import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.test.reimportoracle.OracleDatabase
import com.moneymanager.test.reimportoracle.OracleScenario
import kotlinx.coroutines.flow.first

/** What the old app makes of [scenario], importing its sources one after the other. */
suspend fun oldBalances(scenario: OracleScenario): Balances =
    OracleDatabase.with(scenario) {
        import()
        db.balances()
    }

/**
 * The balances in a database of the old app, without the accounts of Koinly and the like. Those hold what another program
 * says, which v2 keeps without making accounts of it (docs/v2/design/database/reconciliation.md, "Comparison sources").
 */
suspend fun DatabaseComponent.balances(): Balances {
    maintenanceService.refreshMaterializedViews()
    val othersAccounts =
        accountAttributeRepository
            .getAll()
            .first()
            .filter { it.attributeType.id.id == WellKnownIds.ACCOUNT_RECONCILIATION_SOURCE_ATTR_TYPE_ID }
            .map { it.accountId }
            .toSet()
    val names =
        accountRepository
            .getAllAccounts()
            .first()
            .filter { it.id !in othersAccounts }
            .associate { it.id to it.name }
    return Balances(
        transactionRepository.getAccountBalances().first().mapNotNull { balance ->
            names[balance.accountId]?.let { Holding(it, balance.balance.asset.code) to balance.balance.toDisplayValue() }
        },
    )
}
