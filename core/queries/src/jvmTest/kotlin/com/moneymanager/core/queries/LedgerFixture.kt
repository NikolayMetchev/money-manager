package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** Writes ledger rows directly, without the engine, for tests of what is read back. */
class LedgerFixture(
    val database: MoneyManagerDatabase,
) {
    private val ledger = database.ledgerQueries

    private suspend fun entity(
        kind: String,
        name: String,
    ): Long {
        database.entitiesQueries.insertEntity(kind, name)
        return ledger.lastId().awaitAsOne()
    }

    suspend fun account(name: String): Account = Account(entity("ACCOUNT", name).also { database.entitiesQueries.insertAccount(it) }, name)

    suspend fun asset(symbol: String): Asset =
        Asset(entity("ASSET", symbol).also { database.assetsQueries.insertAsset(it, symbol) }, symbol)

    suspend fun transaction(
        date: String,
        vararg legs: Entry,
        description: String = "Payment",
    ): Long {
        ledger.insertTransaction(date, description)
        val id = ledger.lastId().awaitAsOne()
        for (entry in legs) leg(id, entry)
        return id
    }

    suspend fun leg(
        transaction: Long,
        entry: Entry,
    ) {
        ledger.insertLeg(transaction, entry.account.name, entry.asset.symbol, entry.amount)
        val id = ledger.lastId().awaitAsOne()
        entry.account.id
            .takeIf { it != 0L }
            ?.let { database.entitiesQueries.saveLegAccount(id, it) }
        database.assetsQueries.saveLegAsset(id, entry.asset.id)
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
