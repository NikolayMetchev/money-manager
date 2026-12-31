package com.moneymanager.test.database

import app.cash.sqldelight.db.use
import com.moneymanager.database.FileLedgerStore
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.files.readBytes
import com.moneymanager.sqlite3.driver.fileSqliteDriver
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
    fileSqliteDriver(Path(location), busyTimeoutMillis = 1_000, writeAheadLog = false).use { driver ->
        otherTables(versionOne).forEach { driver.execute(null, it, 0).await() }
    }
}

actual suspend fun TestLedgers.readBytes(): ByteArray = readBytes(Path(location))
