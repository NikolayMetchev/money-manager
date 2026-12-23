package com.moneymanager.test.database

import com.moneymanager.domain.model.DbLocation
import com.moneymanager.sqlite3.driver.sqliteRequest
import com.moneymanager.test.sqlite3.MemorySqliteChannel
import kotlin.random.Random

actual fun createTestDatabaseLocation(): DbLocation = DbLocation("/moneymanager-test-${Random.nextLong().toULong()}.db")

actual fun deleteTestDatabase(location: DbLocation) {
    val _ = runCatching { MemorySqliteChannel.post(sqliteRequest("delete", location.path)) }
}

actual val testDatabasesAreFiles: Boolean = false
