package com.moneymanager.importer

import com.moneymanager.database.LedgerDatabase

/** The wizard was finished or skipped, so it doesn't come back by itself. A setting, which has no history. */
suspend fun LedgerDatabase.finishSetup() = completeSetup()
