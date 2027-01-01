package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.database.sourcePath
import com.moneymanager.database.sql.read.ledger.SourceListing
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.accounts.survivor
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

enum class SourceState {
    IN_USE,

    /** It arrived and is kept, and nothing of it was added. */
    NOT_ADDED,
    REMOVED,
}

/** A folder that has a file, and where in it. */
data class SourcePlacing(
    val folder: Long,
    val folderName: String,
    val path: String,
    val root: String,
) {
    val fullPath: String get() = sourcePath(root, path)
}

data class SourceItem(
    val id: Long,
    val kind: SourceKind,
    /** The file's or connection's name; for what a person typed, its first payment's description, else what it is about. */
    val name: String,
    val key: SourceKey,
    val strategy: String?,
    val state: SourceState,
    val records: Long,
    /** Rows or items that couldn't be read. */
    val unread: Long,
    val firstDate: String?,
    val lastDate: String?,
    /** When it was first added, or else when it was made. */
    val addedAt: String,
    val device: String?,
    val places: List<SourcePlacing>,
    /** The accounts it is a statement of, by their ids. */
    val accounts: Set<Long> = emptySet(),
    /** The comparison that it is a file of, if it is one. */
    val comparison: String? = null,
    /** When a download was started. Null for what wasn't downloaded. */
    val startedAt: Instant? = null,
) {
    val displayName: String get() = places.displayName(name)
}

/** A file of a folder that couldn't be read, so isn't a source yet. */
data class WaitingFolderFile(
    val folderId: Long,
    val folder: String,
    val path: String,
    val reason: String,
    val fileKey: String,
    val driveId: String?,
) {
    val drivePdf: Boolean get() = driveId != null && path.endsWith(".pdf", ignoreCase = true)
}

/** An account that the list of sources can be narrowed to. */
data class ListedAccount(
    val id: Long,
    val name: String,
    val owners: Set<Long>,
)

data class SourceList(
    /** Newest first, by the days they cover. */
    val sources: List<SourceItem>,
    val waiting: List<WaitingFolderFile>,
    /** The accounts of one's own that the sources are statements of, by name. */
    val accounts: List<ListedAccount> = emptyList(),
    /** Those who own one of [accounts], by their ids. */
    val people: Map<Long, String> = emptyMap(),
    /** Up to when each download fetched everything, by its source. */
    val reaches: Map<Long, LocalDate> = emptyMap(),
    /** Every folder that is looked through, also one that nothing came from. */
    val folders: List<FolderEntry> = emptyList(),
    /** The device that asks, by the value that tells it from others. */
    val installation: String? = null,
)

data class SourceEvent(
    val change: Long,
    val happenedAt: String,
    val device: String,
    /** ADDED, READ_AGAIN, REMOVED or RESTORED. */
    val action: String,
)

/** An account that a source is a statement of. One that legs only name, such as Unidentified, has no id. */
data class SourceAccount(
    val name: String,
    val id: Long?,
)

/** What the page of one source says besides its content. */
data class SourceOverview(
    val source: SourceItem,
    /** The accounts it is a statement of. */
    val accounts: List<SourceAccount>,
    val payments: Long,
    /** Those that no other source says. */
    val onlyHere: Long,
    val history: List<SourceEvent>,
)

internal suspend fun LedgerDatabase.sourcePlacings(only: Long = 0): Map<Long, List<SourcePlacing>> =
    read.queriesQueries
        .sourcePlaces(only)
        .awaitAsList()
        .groupBy({ it.source_id }, SourcePlacingMapper::map)

internal fun List<SourcePlacing>.displayName(fallback: String): String = joinToString { it.fullPath }.ifEmpty { fallback }

internal suspend fun LedgerDatabase.sourceItems(only: Long): List<SourceItem> {
    val places = sourcePlacings(only)
    val comparisons =
        read.queriesQueries
            .sourceComparisons()
            .awaitAsList()
            .associate { it.source_id to it.name }
    val about =
        read.queriesQueries
            .sourceEntityNames(only)
            .awaitAsList()
            .groupBy { it.source_id }
            .mapValues { [_, entities] ->
                // A fee names its asset too, which says little beside the accounts.
                entities.filter { it.kind != "ASSET" }.ifEmpty { entities }.joinToString { it.name }
            }
    return read.queriesQueries
        .sourceListing(only)
        .awaitAsList()
        .map { it.item(places[it.id].orEmpty(), about[it.id].orEmpty()).copy(comparison = comparisons[it.id]) }
        .sortedWith(compareByDescending<SourceItem> { it.lastDate ?: it.addedAt }.thenByDescending { it.id })
}

private fun SourceListing.item(
    places: List<SourcePlacing>,
    about: String,
): SourceItem =
    SourceItem(
        id,
        when {
            is_file -> SourceKind.FILE
            is_download -> SourceKind.DOWNLOAD
            else -> SourceKind.TYPED
        },
        name.ifEmpty { first_description }.ifEmpty { about },
        SourceKey(source_key),
        strategy.ifEmpty { null },
        when {
            removed -> SourceState.REMOVED
            added -> SourceState.IN_USE
            else -> SourceState.NOT_ADDED
        },
        records,
        unread,
        first_date.ifEmpty { null },
        last_date.ifEmpty { null },
        added_at,
        device.ifEmpty { null },
        places,
        emptySet(),
        startedAt = if (is_download) started_at.takeIf { it > 0 }?.let(Instant::fromEpochMilliseconds) ?: Instant.parse(added_at) else null,
    )

internal suspend fun LedgerDatabase.sourceOverview(id: Long): SourceOverview? {
    val item = sourceItems(id).firstOrNull() ?: return null
    val payments = read.queriesQueries.sourcePayments(id).awaitAsOne()
    return SourceOverview(
        item,
        read.queriesQueries
            .sourceOwnAccounts(id)
            .awaitAsList()
            .map { SourceAccount(it.account, it.account_id.takeIf { own -> own > 0 }) },
        payments.payments,
        payments.only_here ?: 0,
        read.queriesQueries
            .sourceHistory(id)
            .awaitAsList()
            .map(SourceEventMapper::map),
    )
}

/** Everything the app has been told, with what the list can be narrowed by. */
internal suspend fun LedgerDatabase.sourceList(): SourceList {
    val merges = repositories.accounts.merges()
    val statements =
        read.queriesQueries
            .sourceStatementAccounts()
            .awaitAsList()
            .groupBy({ it.source_id }) { survivor(it.account_id, merges) }
    val items = sourceItems(only = 0).map { it.copy(accounts = statements[it.id].orEmpty().toSet()) }
    val named =
        read.queriesQueries
            .allAccountNames()
            .awaitAsList()
            .associate { it.id to it.name }
    val owners = repositories.accounts.owners()
    // An account that a source is a statement of is one of ours.
    val accounts =
        items
            .flatMapTo(mutableSetOf()) { it.accounts }
            .mapNotNull { id -> named[id]?.let { ListedAccount(id, it, owners[id].orEmpty()) } }
            .sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
    val owning = accounts.flatMapTo(mutableSetOf()) { it.owners }
    return SourceList(
        items,
        read.queriesQueries
            .waitingFolderFiles()
            .awaitAsList()
            .map(WaitingFolderFileMapper::map),
        accounts,
        read.queriesQueries
            .everyPerson()
            .awaitAsList()
            .filter { it.id in owning }
            .associate { it.id to it.name },
        reaches(),
        SetupQueries(this).folders(),
    )
}

internal suspend fun LedgerDatabase.reaches(): Map<Long, LocalDate> =
    read.queriesQueries
        .downloadReach()
        .awaitAsList()
        .mapNotNull { reach ->
            reach.covers_until?.let { reach.source_id to Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date }
        }.toMap()
