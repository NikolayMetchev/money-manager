package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.fromLedgerUnits

data class PersonEntry(
    val id: Long,
    val name: String,
    val favourite: Boolean,
    val accounts: List<AccountName>,
)

data class AssetEntry(
    val id: Long,
    val symbol: String,
    val name: String,
    val kind: String?,
    val decimals: Long?,
    val identifiers: List<Identifier>,
)

data class StrategyEntry(
    val id: Long,
    val name: String,
    /** Hidden, but kept for what was read with it. */
    val removed: Boolean,
)

data class ConnectionEntry(
    val id: Long,
    val name: String,
    val strategy: String,
    val lastDownload: String?,
)

data class FolderAccount(
    val path: String,
    val account: AccountName,
)

data class FolderEntry(
    val id: Long,
    val name: String,
    val localPath: String?,
    /** The device that has [localPath]. */
    val device: String?,
    val driveId: String?,
    /** New files are added without asking. */
    val unasked: Boolean,
    val files: Long,
    val added: Long,
    /** The account that the files of a path inside the folder go into; the folder itself is the empty path. */
    val accounts: List<FolderAccount> = emptyList(),
)

data class OrderEntry(
    val id: Long,
    val type: String,
    val number: String,
    val account: String,
    val placedAt: Long,
    val side: String,
    val state: String,
    val asset: String,
    val against: String,
    val quantity: BigDecimal?,
    /** Which of the two assets [quantity] is in: `ASSET` or `AGAINST`. */
    val quantityIn: String?,
    val limitPrice: BigDecimal?,
    /** The trades that filled it. */
    val transactions: List<Long>,
)

data class Defaults(
    val currency: String?,
    val location: String?,
    val locations: List<String>,
)

/** The Set-up place: how is it all arranged? */
class SetupQueries(
    private val database: MoneyManagerDatabase,
) {
    suspend fun people(): List<PersonEntry> {
        val accounts = AccountQueries(database).snapshot()
        val favourites =
            database.queriesQueries
                .everyPerson()
                .awaitAsList()
                .associate { it.id to it.favourite }
        return accounts.people.map { person ->
            PersonEntry(
                person.id,
                person.name,
                favourites.getValue(person.id),
                accounts.accounts.filter { person in it.owners }.map { it.account },
            )
        }
    }

    suspend fun assets(): List<AssetEntry> =
        database.transactionWithResult {
            val identifiers =
                database.queriesQueries.everyIdentifier().awaitAsList().groupBy(
                    { it.entity_id },
                    { Identifier(it.name, it.identifier_value) },
                )
            database.queriesQueries.everyAsset().awaitAsList().map {
                AssetEntry(
                    it.id,
                    it.symbol,
                    it.name,
                    it.kind.ifEmpty { null },
                    it.decimals.takeIf { decimals -> decimals >= 0 },
                    identifiers[it.id].orEmpty().distinct(),
                )
            }
        }

    suspend fun strategies(): List<StrategyEntry> =
        database.queriesQueries
            .strategyList()
            .awaitAsList()
            .map { StrategyEntry(it.id, it.name, it.removed) }

    suspend fun connections(): List<ConnectionEntry> =
        database.queriesQueries.connectionList().awaitAsList().map {
            ConnectionEntry(it.id, it.name, it.strategy, it.last_download.ifEmpty { null })
        }

    suspend fun folders(): List<FolderEntry> =
        database.transactionWithResult {
            val accounts =
                database.queriesQueries.folderAccounts().awaitAsList().groupBy({ it.folder_id }) {
                    FolderAccount(it.path, AccountName(AccountKey.Linked(it.account_id), it.name))
                }
            database.queriesQueries.folderList().awaitAsList().map {
                FolderEntry(
                    it.id,
                    it.name,
                    it.local_path.ifEmpty { null },
                    it.device.ifEmpty { null },
                    it.drive_id.ifEmpty { null },
                    it.unasked,
                    it.files,
                    it.added,
                    accounts[it.id].orEmpty(),
                )
            }
        }

    suspend fun orders(): List<OrderEntry> =
        database.transactionWithResult {
            val trades =
                database.queriesQueries
                    .orderTransactions()
                    .awaitAsList()
                    .groupBy({ it.order_id }, { it.transaction_id })
            database.queriesQueries.orderList().awaitAsList().map {
                OrderEntry(
                    it.id,
                    it.type,
                    it.number,
                    it.account,
                    it.placed_at,
                    it.side,
                    it.state,
                    it.asset,
                    it.against_asset,
                    it.quantity.ifEmpty { null }?.let(::fromLedgerUnits),
                    it.measured_in.ifEmpty { null },
                    it.price_limit.ifEmpty { null }?.let(::fromLedgerUnits),
                    trades[it.id].orEmpty(),
                )
            }
        }

    suspend fun defaults(): Defaults =
        database.transactionWithResult {
            val settings = database.queriesQueries.defaultSettings().awaitAsOne()
            Defaults(
                settings.currency.ifEmpty { null },
                settings.location.ifEmpty { null },
                database.queriesQueries.locationList().awaitAsList(),
            )
        }
}
