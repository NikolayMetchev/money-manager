package com.moneymanager.remotestorage.sync

import com.moneymanager.database.LedgerOpenException
import com.moneymanager.database.LedgerStore
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.session.rememberDatabase
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

private const val NOT_IN_A_FILE_NAME = "/\\:*?\"<>|"

/**
 * Writes the copy that loses, when two differ, to a database of its own on this device. It is named for the database and
 * the day, has no copy in the cloud, and is listed with the other databases.
 */
internal class SetAside(
    private val store: LedgerStore,
    private val settings: LocalSettings,
    private val clock: Clock,
) {
    /** Writes [image], whose mark is [mark], beside the database at [location] and returns where. */
    suspend fun write(
        location: String,
        database: String,
        mark: String,
        image: ByteArray,
    ): String {
        val day = clock.now().toLocalDateTime(TimeZoneContext.System.currentTimeZone()).date
        val safe = database.map { if (it in NOT_IN_A_FILE_NAME || it.isISOControl()) '-' else it }.joinToString("")
        val name = "$safe, set aside $day"
        var number = 1
        var target = store.beside(location, name)
        // An upload that failed wrote it already: the same copy isn't written twice, and nothing is written over.
        while (store.exists(target)) {
            if (markAt(target) == mark) return target
            target = store.beside(location, "$name ${++number}")
        }
        store.replace(target, image)
        rememberDatabase(settings, target)
        return target
    }

    private suspend fun markAt(location: String): String? =
        try {
            store.open(location).use { it.mark() }
        } catch (_: LedgerOpenException) {
            null
        }
}
