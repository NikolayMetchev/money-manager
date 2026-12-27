package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne

/** The first completion changes the database mark even though it adds no ledger history. */
suspend fun LedgerDatabase.completeSetup() {
    this.transaction {
        if (!read.settingsQueries.setupWizardCompleted().awaitAsOne()) {
            write.settingsQueries.completeSetupWizard()
            write.ledgerQueries.renewMark()
        }
    }
}
