package com.moneymanager.test.database

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.moneymanager.database.AndroidLedgerStore
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.files.readBytes
import kotlinx.io.files.Path
import kotlin.random.Random

private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

actual fun testLedgers(onCreate: suspend (MoneyManagerDatabase) -> Unit): TestLedgers {
    val name = "mm-ledger-${Random.nextLong().toULong()}.db"
    val store = AndroidLedgerStore(context, onCreate)
    return TestLedgers(store, store.canonical(name)) {
        val _ = context.deleteDatabase(name)
    }
}

actual suspend fun TestLedgers.writeOtherDatabase(versionOne: Boolean) {
    context.getDatabasePath(location).parentFile?.mkdirs()
    SQLiteDatabase.openOrCreateDatabase(location, null).use { database ->
        otherTables(versionOne).forEach(database::execSQL)
    }
}

actual suspend fun TestLedgers.readBytes(): ByteArray = readBytes(Path(location))
