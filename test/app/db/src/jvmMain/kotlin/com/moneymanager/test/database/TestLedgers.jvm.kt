package com.moneymanager.test.database

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.FileLedgerStore
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.files.readBytes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

actual fun testLedgers(
    dispatcher: CoroutineDispatcher,
    onCreate: suspend (LedgerDatabase) -> Unit,
): TestLedgers {
    val path = Path(SystemTemporaryDirectory, "mm-ledger-${Random.nextLong().toULong()}.db")
    return TestLedgers(FileLedgerStore(dispatcher, onCreate), path.toString()) { SystemFileSystem.delete(path, mustExist = false) }
}

actual suspend fun TestLedgers.writeOtherDatabase(versionOne: Boolean) {
    JdbcSqliteDriver("jdbc:sqlite:$location").use { driver ->
        otherTables(versionOne).forEach { driver.execute(null, it, 0) }
    }
}

actual suspend fun TestLedgers.readBytes(): ByteArray = readBytes(Path(location))
