package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.sql.SourceListing
import com.moneymanager.core.model.SourceKey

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
)

data class SourceItem(
    val id: Long,
    val kind: SourceKind,
    /** The file's name or the connection's; for what a person typed, the description of its first payment. */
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
)

/** A file of a folder that couldn't be read, so isn't a source yet. */
data class WaitingFolderFile(
    val folder: String,
    val path: String,
    val reason: String,
)

data class SourceList(
    /** Newest first, by the days they cover. */
    val sources: List<SourceItem>,
    val waiting: List<WaitingFolderFile>,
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

internal suspend fun MoneyManagerDatabase.sourceItems(only: Long): List<SourceItem> {
    val places =
        queriesQueries.sourcePlaces().awaitAsList().groupBy({ it.source_id }) {
            SourcePlacing(it.folder_id, it.folder_name, it.path)
        }
    return queriesQueries
        .sourceListing(only)
        .awaitAsList()
        .map { it.item(places[it.id].orEmpty()) }
        .sortedWith(compareByDescending<SourceItem> { it.lastDate ?: it.addedAt }.thenByDescending { it.id })
}

private fun SourceListing.item(places: List<SourcePlacing>): SourceItem =
    SourceItem(
        id,
        when {
            is_file -> SourceKind.FILE
            is_download -> SourceKind.DOWNLOAD
            else -> SourceKind.TYPED
        },
        name.ifEmpty { first_description },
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
    )

internal suspend fun MoneyManagerDatabase.sourceOverview(id: Long): SourceOverview? {
    val item = sourceItems(id).firstOrNull() ?: return null
    val payments = queriesQueries.sourcePayments(id).awaitAsOne()
    return SourceOverview(
        item,
        queriesQueries.sourceOwnAccounts(id).awaitAsList().map { SourceAccount(it.account, it.account_id.takeIf { own -> own > 0 }) },
        payments.payments,
        payments.only_here ?: 0,
        queriesQueries.sourceHistory(id).awaitAsList().map { SourceEvent(it.id, it.happened_at, it.device, it.action) },
    )
}
