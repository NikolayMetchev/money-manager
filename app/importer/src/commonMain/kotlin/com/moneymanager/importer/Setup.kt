package com.moneymanager.importer

import com.moneymanager.database.completeSetup
import com.moneymanager.database.sql.MoneyManagerDatabase

/** The wizard was finished or skipped, so it doesn't come back by itself. A setting, which has no history. */
suspend fun MoneyManagerDatabase.finishSetup() = completeSetup()
