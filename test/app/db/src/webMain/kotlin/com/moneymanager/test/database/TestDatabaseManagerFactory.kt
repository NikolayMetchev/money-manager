package com.moneymanager.test.database

import com.moneymanager.database.DatabaseManager
import com.moneymanager.database.WebDatabaseManager
import com.moneymanager.test.sqlite3.MemorySqliteChannel

actual fun createTestDatabaseManager(): DatabaseManager = WebDatabaseManager(MemorySqliteChannel, currenciesToSeed = { testCurrencies })
