package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.time.Instant

/** Writes ledger rows directly, without the engine, for tests of what is read back. */
class LedgerFixture(
    val database: LedgerDatabase,
) {
    private val ledgerReads = database.read.ledgerQueries
    private val ledgerWrites = database.write.ledgerQueries

    private suspend fun entity(
        kind: String,
        name: String,
    ): Long {
        database.write.entitiesQueries.insertEntity(kind, name)
        return ledgerReads.lastId().awaitAsOne()
    }

    suspend fun account(name: String): Account =
        Account(entity("ACCOUNT", name).also { database.write.entitiesQueries.insertAccount(it) }, name)

    suspend fun asset(symbol: String): Asset =
        Asset(entity("ASSET", symbol).also { database.write.assetsQueries.insertAsset(it, symbol) }, symbol)

    suspend fun transaction(
        date: String,
        vararg legs: Entry,
        description: String = "Payment",
        time: String? = null,
    ): Long {
        val [timestamp, dateOnly] = stored(date, time)
        ledgerWrites.insertTransaction(date, timestamp, dateOnly, description)
        val id = ledgerReads.lastId().awaitAsOne()
        for (entry in legs) leg(id, entry, date, time)
        return id
    }

    suspend fun leg(
        transaction: Long,
        entry: Entry,
        date: String,
        time: String? = null,
    ) {
        val [timestamp, dateOnly] = stored(date, time)
        ledgerWrites.insertLeg(transaction, entry.account.name, entry.asset.symbol, entry.amount, date, timestamp, dateOnly)
        val id = ledgerReads.lastId().awaitAsOne()
        entry.account.id
            .takeIf { it != 0L }
            ?.let { database.write.entitiesQueries.saveLegAccount(id, it) }
        database.write.assetsQueries.saveLegAsset(id, entry.asset.id)
    }

    /** Gives a transaction and its amounts another date. */
    suspend fun move(
        transaction: Long,
        date: String,
    ) {
        val [timestamp, dateOnly] = stored(date, null)
        val legs = ledgerReads.transactionLegsWithAccounts(transaction).awaitAsList()
        ledgerWrites.deleteTransactionLegs(transaction)
        ledgerWrites.updateTransaction(date, timestamp, dateOnly, "Payment", transaction)
        for (old in legs) {
            val account = Account(old.account_id ?: 0, old.account)
            leg(transaction, Entry(account, Asset(checkNotNull(old.asset_id), old.asset), old.amount), date)
        }
    }

    /** [time] is `HH:MM` in UTC, or null if only the date is known. */
    private fun stored(
        date: String,
        time: String?,
    ): Pair<Long, Long> {
        val instant = time?.let { Instant.parse("${date}T$it:00Z") } ?: LocalDate.parse(date).atStartOfDayIn(TimeZone.UTC)
        return instant.toEpochMilliseconds() to if (time == null) 1L else 0L
    }
}

data class Account(
    val id: Long,
    val name: String,
) {
    val key: AccountKey get() = if (id == 0L) AccountKey.Named(name) else AccountKey.Linked(id)
}

data class Asset(
    val id: Long,
    val symbol: String,
) {
    val key: AssetKey get() = AssetKey.Linked(id)
}

data class Entry(
    val account: Account,
    val asset: Asset,
    val amount: String,
)
