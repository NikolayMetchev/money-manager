package com.moneymanager.presenter.status

import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.Remembered
import kotlinx.serialization.builtins.serializer

/** Whether a database is removed from this device once the cloud has it, when it is closed. */
internal val REMOVE_ON_CLOSE = Remembered("removeOnClose", Boolean.serializer(), false)

internal fun DeviceMemory.removeOnClose(database: String): Boolean = database(database)[REMOVE_ON_CLOSE]

internal fun DeviceMemory.rememberRemoveOnClose(
    database: String,
    remove: Boolean,
) {
    database(database)[REMOVE_ON_CLOSE] = remove
}
