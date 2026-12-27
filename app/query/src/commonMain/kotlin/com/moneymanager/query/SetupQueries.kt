package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.di.repositories
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.domain.model.accounts.survivor
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

data class PersonEntry(
    val id: Long,
    val name: String,
    val favourite: Boolean,
    val accounts: List<AccountName>,
    /** What else they have been called, old names among them. */
    val otherNames: List<String> = emptyList(),
    val identifiers: List<Identifier> = emptyList(),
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
    /** The value that tells the device that has [localPath] from others. */
    val installation: String? = null,
    /** The files and folders inside it that aren't looked at. */
    val skipped: List<String> = emptyList(),
)

data class Defaults(
    val currency: String?,
    val location: String?,
    val locations: List<String>,
)

/** The Set-up place: how is it all arranged? */
class SetupQueries(
    private val database: LedgerDatabase,
) {
    suspend fun people(): List<PersonEntry> {
        val accounts = database.repositories.accounts.snapshot()
        val favourites =
            database.read.queriesQueries
                .everyPerson()
                .awaitAsList()
                .associate { it.id to it.favourite }
        val merges = database.repositories.accounts.merges()
        val names =
            database.read.queriesQueries
                .everyName()
                .awaitAsList()
                .groupBy({ survivor(it.entity_id, merges) }, { it.name })
        val identifiers =
            database.read.queriesQueries.everyIdentifier().awaitAsList().groupBy(
                { survivor(it.entity_id, merges) },
                EveryIdentifierMapper::map,
            )
        return accounts.people.map { person ->
            PersonEntry(
                person.id,
                person.name,
                favourites.getValue(person.id),
                accounts.accounts.filter { person in it.owners }.map { it.account },
                names[person.id].orEmpty().filter { it != person.name }.distinct(),
                identifiers[person.id].orEmpty().distinct(),
            )
        }
    }

    /** Those not merged into another, favourites first, then by name, with the accounts that each owns. */
    suspend fun peopleToArrange(): List<PersonEntry> =
        database.transactionWithResult {
            val merged = mergesInForce()
            people()
                .filter { it.id !in merged }
                .sortedWith(compareByDescending<PersonEntry> { it.favourite }.thenBy { it.name.lowercase() })
        }

    /** Null if there is no such person. One merged into another is that one. */
    suspend fun person(id: Long): PersonDetail? = database.transactionWithResult { personDetail(database, id) }

    /** Those not merged into another, with what our accounts hold of each together. */
    suspend fun assetsHeld(): List<AssetHeld> =
        database.transactionWithResult {
            val merged = mergesInForce()
            val own =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .filter { it.own }
            val held =
                own
                    .flatMap { it.balances }
                    .groupingBy { it.asset.key }
                    .fold(BigDecimal.ZERO) { total, amount -> total + amount.value }
            assets()
                .filter { it.id !in merged }
                .map { AssetHeld(it, held[AssetKey.Linked(it.id)] ?: BigDecimal.ZERO) }
        }

    /** Null if there is no such asset. One merged into another is that one. */
    suspend fun asset(id: Long): AssetDetail? = database.transactionWithResult { assetDetail(database, id) }

    /** The tree of categories, in the order of their names. */
    suspend fun categories(): List<CategoryEntry> =
        database.transactionWithResult {
            val nodes = SpendingQueries(database).categories()
            val given =
                database.read.queriesQueries
                    .everyTransactionCategory()
                    .awaitAsList()
                    .groupingBy { it.category_id }
                    .eachCount()
            val inside = nodes.groupBy { it.parent }

            fun payments(category: Long): Int = (given[category] ?: 0) + inside[category].orEmpty().sumOf { payments(it.id) }
            nodes.map { CategoryEntry(it.id, it.name, it.parent, payments(it.id)) }
        }

    suspend fun locations(): List<LocationEntry> =
        database.transactionWithResult {
            val queries = database.read.settingsQueries
            val default = queries.defaultLocation().awaitAsOneOrNull()
            queries.holidayCalendars().awaitAsList().map { calendar ->
                LocationEntry(
                    calendar.id,
                    calendar.name,
                    calendar.time_zone,
                    queries.calendarWeekend(calendar.id).awaitAsList().mapTo(mutableSetOf()) { DayOfWeek(it.toInt()) },
                    queries.calendarHolidays(calendar.id).awaitAsList().map(LocalDate::parse),
                    queries.accountNamesAt(calendar.id).awaitAsList(),
                    calendar.id == default,
                )
            }
        }

    private suspend fun mergesInForce(): Set<Long> =
        database.read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .mapTo(mutableSetOf()) { it.entity_id }

    suspend fun assets(): List<AssetEntry> =
        database.transactionWithResult {
            val identifiers =
                database.read.queriesQueries.everyIdentifier().awaitAsList().groupBy(
                    { it.entity_id },
                    EveryIdentifierMapper::map,
                )
            database.read.queriesQueries.everyAsset().awaitAsList().map {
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
        database.read.queriesQueries
            .strategyList()
            .awaitAsList()
            .map { StrategyEntry(it.id, it.name, it.removed) }

    suspend fun connections(): List<ConnectionEntry> =
        database.read.queriesQueries.connectionList().awaitAsList().map {
            ConnectionEntry(it.id, it.name, it.strategy, it.last_download.ifEmpty { null })
        }

    suspend fun folders(): List<FolderEntry> =
        database.transactionWithResult {
            val accounts =
                database.read.queriesQueries.folderAccounts().awaitAsList().groupBy({ it.folder_id }) {
                    FolderAccount(it.path, AccountName(AccountKey.Linked(it.account_id), it.name))
                }
            database.read.queriesQueries.folderList().awaitAsList().map {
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
                    it.installation.ifEmpty { null },
                    database.read.importFoldersQueries
                        .skippedFolderPaths(it.id)
                        .awaitAsList(),
                )
            }
        }

    suspend fun defaults(): Defaults =
        database.transactionWithResult {
            val settings =
                database.read.queriesQueries
                    .defaultSettings()
                    .awaitAsOne()
            Defaults(
                settings.currency.ifEmpty { null },
                settings.location.ifEmpty { null },
                database.read.queriesQueries
                    .locationList()
                    .awaitAsList(),
            )
        }
}
