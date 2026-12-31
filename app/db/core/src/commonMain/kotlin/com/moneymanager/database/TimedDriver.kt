package com.moneymanager.database

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import co.touchlab.kermit.Logger
import kotlin.time.Duration
import kotlin.time.TimeSource

internal fun SqlDriver.withQueryTiming(): TimedDriver = (this as? TimedDriver) ?: TimedDriver(this)

/** Times execution and cursor consumption for both blocking drivers and the browser's deferred results. */
internal class TimedDriver(
    internal val delegate: SqlDriver,
    private val logger: Logger = sqlLogger,
) : SqlDriver by delegate,
    SuspendingTransacter.TransactionDispatcher {
    override suspend fun <R> dispatch(transaction: suspend () -> R): R =
        if (delegate is SuspendingTransacter.TransactionDispatcher) delegate.dispatch(transaction) else transaction()

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> = timedResult("query", sql) { delegate.executeQuery(identifier, sql, mapper, parameters, binders) }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> = timedResult("execute", sql) { delegate.execute(identifier, sql, parameters, binders) }

    private fun <R> timedResult(
        operation: String,
        sql: String,
        execute: () -> QueryResult<R>,
    ): QueryResult<R> {
        val start = TimeSource.Monotonic.markNow()
        val result =
            try {
                execute()
            } catch (expectedFailure: Throwable) {
                logger.logSql(operation, sql, start.elapsedNow(), succeeded = false)
                throw expectedFailure
            }
        val elapsed = start.elapsedNow()
        return when (result) {
            is QueryResult.Value -> {
                logger.logSql(operation, sql, elapsed, succeeded = true)
                result
            }

            is QueryResult.AsyncValue -> {
                QueryResult.AsyncValue { timeSql(operation, sql, elapsed, logger) { result.await() } }
            }
        }
    }
}

/** Also covers format probes that must use a platform API to open a database read-only. */
internal inline fun <R> timeSql(
    operation: String,
    sql: String,
    alreadyElapsed: Duration = Duration.ZERO,
    logger: Logger = sqlLogger,
    execute: () -> R,
): R {
    val start = TimeSource.Monotonic.markNow()
    var succeeded = false
    try {
        return execute().also { succeeded = true }
    } finally {
        logger.logSql(operation, sql, alreadyElapsed + start.elapsedNow(), succeeded)
    }
}

/** The tag front ends use to route statement timings. */
const val LEDGER_SQL_LOG_TAG = "LedgerSql"

private val sqlLogger = Logger.withTag(LEDGER_SQL_LOG_TAG)

internal fun Logger.logSql(
    operation: String,
    sql: String,
    elapsed: Duration,
    succeeded: Boolean,
) {
    i {
        val status = if (succeeded) "ok" else "failed"
        val statement = safeSqlForLog(sql).lineSequence().joinToString(" ") { it.trim() }
        "$operation $status in $elapsed | $statement"
    }
}
