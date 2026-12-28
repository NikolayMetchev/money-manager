package com.moneymanager.test.database.read

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LedgerDriverAccess
import com.moneymanager.test.database.sql.read.MoneyManagerDatabase

/** The reads that only tests make, over the same driver as the app's queries. */
@OptIn(LedgerDriverAccess::class)
val LedgerDatabase.testReads: MoneyManagerDatabase
    get() = MoneyManagerDatabase(driver)
