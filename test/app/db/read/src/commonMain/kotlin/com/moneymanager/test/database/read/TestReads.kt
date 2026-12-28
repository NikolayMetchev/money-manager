package com.moneymanager.test.database.read

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.test.database.sql.read.MoneyManagerDatabase

/** The reads that only tests make, over the same driver as the app's queries. */
val LedgerDatabase.testReads: MoneyManagerDatabase
    get() = over { MoneyManagerDatabase(it) }
