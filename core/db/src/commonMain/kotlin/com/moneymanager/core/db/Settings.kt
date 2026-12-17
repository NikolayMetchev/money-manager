package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** The first completion changes the database mark even though it adds no ledger history. */
suspend fun MoneyManagerDatabase.completeSetup() {
    this.transaction {
        if (!settingsQueries.setupWizardCompleted().awaitAsOne()) {
            settingsQueries.completeSetupWizard()
            ledgerQueries.renewMark()
        }
    }
}
