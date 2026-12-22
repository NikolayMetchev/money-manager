package com.moneymanager.screens.cli

import com.github.ajalt.clikt.core.UsageError
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.session.DatabaseHooks
import com.moneymanager.core.session.Databases
import com.moneymanager.core.session.Startup
import com.moneymanager.files.expandTilde

/**
 * How a command gets its database: the one named by `--db`, or the one opened last. `mm` never creates one, as a
 * mistyped path would then look like an empty database.
 */
internal class CliDatabase(
    private val platform: CliPlatform,
    private val named: String?,
    /** What has to happen around a database that is kept somewhere else as well. */
    private val hooks: DatabaseHooks = DatabaseHooks.NONE,
) {
    /** Opens the database, runs [block] on it and closes it. */
    suspend fun <T> use(block: suspend (Ledger) -> T): T {
        val databases = Databases(platform.store, platform.settings(), hooks)
        val location =
            when (val startup = databases.startup(named?.let(::expandTilde))) {
                is Startup.Open -> {
                    startup.location
                }

                is Startup.Create -> {
                    throw UsageError("No database at ${startup.location}")
                }

                is Startup.Choose -> {
                    throw UsageError(
                        startup.gone?.let { "The database opened last, $it, is no longer there: pass --db <path>" }
                            ?: "No database to open: pass --db <path>, or open one in the desktop app first",
                    )
                }
            }
        val ledger = databases.open(location)
        try {
            return block(ledger)
        } finally {
            databases.close()
        }
    }
}
