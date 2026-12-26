package com.moneymanager.core.engine

import com.moneymanager.core.db.completeSetup
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** The wizard was finished or skipped, so it doesn't come back by itself. A setting, which has no history. */
suspend fun MoneyManagerDatabase.finishSetup() = completeSetup()
