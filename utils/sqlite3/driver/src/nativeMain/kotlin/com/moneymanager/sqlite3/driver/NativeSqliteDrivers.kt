package com.moneymanager.sqlite3.driver

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.kermit.Logger
import co.touchlab.sqliter.DatabaseConfiguration
import co.touchlab.sqliter.JournalMode
import co.touchlab.sqliter.NO_VERSION_CHECK
import kotlinx.io.files.Path
import co.touchlab.sqliter.interop.Logger as SqliterLogger

/**
 * SQLDelight's native driver on the database [file], with foreign keys on.
 *
 * [NO_VERSION_CHECK] turns off SQLiter's own create/upgrade, which keys off `user_version` and would take
 * every database made on the desktop (version 0) for an empty one. The caller creates the schema, going by
 * whether the file exists, and `user_version` is never written.
 *
 * SQLiter's default logger prints every failed statement to stdout, which would corrupt a command's JSON
 * output; it goes to Kermit instead.
 */
fun fileSqliteDriver(
    file: Path,
    busyTimeoutMillis: Int,
    writeAheadLog: Boolean,
): SqlDriver =
    NativeSqliteDriver(
        DatabaseConfiguration(
            name = file.name,
            version = NO_VERSION_CHECK,
            create = {},
            journalMode = if (writeAheadLog) JournalMode.WAL else JournalMode.DELETE,
            loggingConfig = DatabaseConfiguration.Logging(logger = KermitSqliterLogger),
            extendedConfig =
                DatabaseConfiguration.Extended(
                    foreignKeyConstraints = true,
                    busyTimeout = busyTimeoutMillis,
                    basePath = checkNotNull(file.parent) { "No parent directory: $file" }.toString(),
                ),
        ),
    )

private val logger = Logger.withTag("NativeSqliteDrivers")

/** SQLiter's errors at debug level: the statement's exception still reaches the caller, which reports it. */
private object KermitSqliterLogger : SqliterLogger {
    override val eActive: Boolean = true
    override val vActive: Boolean = false

    override fun trace(message: String) = logger.v { message }

    override fun vWrite(message: String) = logger.v { message }

    override fun eWrite(
        message: String,
        exception: Throwable?,
    ) = logger.d(exception) { message }
}
