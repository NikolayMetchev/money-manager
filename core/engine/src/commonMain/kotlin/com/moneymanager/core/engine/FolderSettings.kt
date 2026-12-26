package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.Device

/**
 * Adds a folder on [device]'s own disk, to be looked through for new files. It is a setting, so it has no history. A
 * folder that is there already is left as it is.
 */
suspend fun MoneyManagerDatabase.addLocalFolder(
    name: String,
    path: String,
    device: Device,
) {
    require(name.isNotBlank()) { "The folder needs a name" }
    require(path.isNotBlank()) { "The folder needs a place" }
    transaction {
        val folders = importFoldersQueries
        folders.registerDevice(device.installation, device.name)
        if (folders.localFoldersForDevice(device.installation).awaitAsList().any { it.path == path }) return@transaction
        val id = folders.deviceByInstallation(device.installation).awaitAsOne().id
        folders.insertFolder(name.trim())
        folders.saveLocalFolder(ledgerQueries.lastId().awaitAsOne(), id, path)
        ledgerQueries.renewMark()
    }
}
