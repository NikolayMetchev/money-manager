package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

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
    suspend fun favouritePeople(): Set<Long> =
        database.read.queriesQueries
            .everyPerson()
            .awaitAsList()
            .filter { it.favourite }
            .mapTo(mutableSetOf()) { it.id }

    suspend fun holidayCalendars(): List<NamedId> =
        database.read.settingsQueries
            .holidayCalendars()
            .awaitAsList()
            .map { NamedId(it.id, it.name) }

    suspend fun calendarId(name: String): Long? =
        database.read.settingsQueries
            .calendarByName(name)
            .awaitAsOneOrNull()
            ?.id

    suspend fun mergedPeople(): Set<Long> =
        database.read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .mapTo(mutableSetOf()) { it.entity_id }

    suspend fun entityName(id: Long): String? =
        database.read.entitiesQueries
            .entityName(id)
            .awaitAsOneOrNull()

    suspend fun activeCategories(): List<NamedId> =
        database.read.categoriesQueries
            .activeCategories()
            .awaitAsList()
            .map { NamedId(it.id, it.name) }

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
