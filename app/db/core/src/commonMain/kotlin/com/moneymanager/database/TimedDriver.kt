package com.moneymanager.database

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import co.touchlab.kermit.Logger
import kotlinx.serialization.json.Json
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
    ): QueryResult<R> = timedResult("query", sql, binders) { bind -> delegate.executeQuery(identifier, sql, mapper, parameters, bind) }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> = timedResult("execute", sql, binders) { bind -> delegate.execute(identifier, sql, parameters, bind) }

    private fun <R> timedResult(
        operation: String,
        sql: String,
        binders: (SqlPreparedStatement.() -> Unit)?,
        execute: ((SqlPreparedStatement.() -> Unit)?) -> QueryResult<R>,
    ): QueryResult<R> {
        val bindings = binders?.let { mutableMapOf<Int, Any?>() }
        val bind: (SqlPreparedStatement.() -> Unit)? =
            if (bindings != null) {
                { binders(LoggingStatement(this, bindings)) }
            } else {
                binders
            }
        val start = TimeSource.Monotonic.markNow()
        val result =
            try {
                execute(bind)
            } catch (expectedFailure: Throwable) {
                logger.logSql(operation, sql, start.elapsedNow(), succeeded = false, bindings = bindings)
                throw expectedFailure
            }
        val elapsed = start.elapsedNow()
        return when (result) {
            is QueryResult.Value -> {
                logger.logSql(operation, sql, elapsed, succeeded = true, bindings = bindings)
                result
            }

            is QueryResult.AsyncValue -> {
                QueryResult.AsyncValue { timeSql(operation, sql, elapsed, logger, bindings) { result.await() } }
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
    bindings: Map<Int, Any?>? = null,
    execute: () -> R,
): R {
    val start = TimeSource.Monotonic.markNow()
    var succeeded = false
    try {
        return execute().also { succeeded = true }
    } finally {
        logger.logSql(operation, sql, alreadyElapsed + start.elapsedNow(), succeeded, bindings)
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
    bindings: Map<Int, Any?>?,
) {
    i {
        val status = if (succeeded) "ok" else "failed"
        val statement = safeSqlForLog(sql).lineSequence().joinToString(" ") { it.trim() }
        val parameters =
            if (bindings.isNullOrEmpty()) {
                ""
            } else {
                bindings.entries.sortedBy { it.key }.joinToString(prefix = " | bindings [", postfix = "]") { [index, value] ->
                    "${index + 1}=${bindingForLog(value)}"
                }
            }
        "$operation $status in $elapsed | $statement$parameters"
    }
}

private fun bindingForLog(value: Any?): String =
    when (value) {
        is String -> Json.encodeToString(value)
        is ByteArray -> "<blob ${value.size} bytes>"
        else -> value.toString()
    }

private class LoggingStatement(
    private val delegate: SqlPreparedStatement,
    private val bindings: MutableMap<Int, Any?>,
) : SqlPreparedStatement {
    override fun bindBytes(
        index: Int,
        bytes: ByteArray?,
    ) {
        bindings[index] = bytes
        delegate.bindBytes(index, bytes)
    }

    override fun bindLong(
        index: Int,
        long: Long?,
    ) {
        bindings[index] = long
        delegate.bindLong(index, long)
    }

    override fun bindDouble(
        index: Int,
        double: Double?,
    ) {
        bindings[index] = double
        delegate.bindDouble(index, double)
    }

    override fun bindString(
        index: Int,
        string: String?,
    ) {
        bindings[index] = string
        delegate.bindString(index, string)
    }

    override fun bindBoolean(
        index: Int,
        boolean: Boolean?,
    ) {
        bindings[index] = boolean
        delegate.bindBoolean(index, boolean)
    }
}
