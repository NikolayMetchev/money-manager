package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write

/** The first completion changes the database mark even though it adds no ledger history. */
suspend fun LedgerDatabase.completeSetup() {
    this.transaction {
        if (!read.settingsQueries.setupWizardCompleted().awaitAsOne()) {
            write.settingsQueries.completeSetupWizard()
            write.ledgerQueries.renewMark()
        }
    }
}
