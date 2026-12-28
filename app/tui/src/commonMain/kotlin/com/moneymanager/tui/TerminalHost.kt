package com.moneymanager.tui

import com.moneymanager.di.AppGraph

/** An open database and what the terminal needs beside it. */
class OpenDatabase(
    val app: AppGraph,
    /** Takes the password of the copy in the cloud until one opens it. */
    val unlockCloud: suspend () -> Unit,
) {
    val databases get() = app.databases
    val cloud get() = app.cloud
    val vault get() = app.vault
    val memory get() = app.memory
}

/**
 * How the terminal opens and closes databases. The command line supplies it, so that `mm tui` follows the same rules as
 * every other command: `--db`, the database opened last, cloud copies and `--push`.
 */
interface TerminalHost {
    /**
     * Opens the database at [location], or the one to start with when null, creating it when a named one isn't there,
     * runs [use] on it and closes it. Questions go to [prompter]. Returns what went wrong with the cloud on closing.
     */
    suspend fun withDatabase(
        location: String?,
        prompter: DialogPrompter,
        use: suspend (OpenDatabase) -> Unit,
    ): String?

    /** A location to offer for a database to open. */
    fun suggested(): String?
}
