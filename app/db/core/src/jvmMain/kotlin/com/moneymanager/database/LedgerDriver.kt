package com.moneymanager.database

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.ConnectionManager.Transaction
import app.cash.sqldelight.driver.jdbc.JdbcCursor
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.cash.sqldelight.driver.jdbc.JdbcPreparedStatement
import org.sqlite.SQLiteConnection
import org.sqlite.SQLiteErrorCode
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.SQLException
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

/**
 * The ledger's SQLite driver on the JVM, which keeps its connections and compiled statements.
 *
 * SQLDelight's `JdbcSqliteDriver` prepares every statement again each time it runs, ignoring the identifier it is given for
 * that. SQLite compiles a statement when it is prepared, so an import of a large ledger spent most of its database time
 * compiling the same few statements (E17). Here each connection keeps a statement per identifier. Statements without one,
 * such as the schema, run once and are closed.
 *
 * A file ledger keeps every connection it opens until it closes, handing an idle one to the next query, and a transaction
 * keeps its connection until it ends. An in-memory ledger has exactly one connection, as another would be another database.
 */
internal class LedgerDriver(
    private val url: String,
    properties: Properties,
) : JdbcDriver() {
    // sqlite-jdbc runs its own `SELECT last_insert_rowid()` after every insert unless told not to, and keeps it open until the
    // statement runs again. A kept insert would then hold a read open on its connection.
    private val properties = Properties().apply { putAll(properties) }.also { it["jdbc.get_generated_keys"] = "false" }
    private val shared: Connection? = if (url.removePrefix("jdbc:sqlite:").let { it.isEmpty() || it == ":memory:" }) open() else null
    private val transactions = ThreadLocal<Transaction>()
    private val idle = ArrayDeque<Connection>()
    private var closed = false
    private val broken: MutableSet<Connection> = ConcurrentHashMap.newKeySet()
    private val statements = ConcurrentHashMap<Connection, MutableMap<Int, Kept>>()
    private val listeners = linkedMapOf<String, MutableSet<Query.Listener>>()

    /** Writes the database to a new file at [path], all pages in one step, so that no write comes in between. */
    fun backupTo(path: String) {
        val connection = getConnection()
        try {
            val database = connection.unwrap(SQLiteConnection::class.java).database
            val result = database.backup("main", path, null, BUSY_PAUSE_MILLIS, BUSY_TIMEOUT_MILLIS / BUSY_PAUSE_MILLIS, ALL_PAGES)
            if (result !=
                SQLiteErrorCode.SQLITE_OK.code
            ) {
                throw SQLException("The database couldn't be copied: ${SQLiteErrorCode.getErrorCode(result)}")
            }
        } finally {
            closeConnection(connection)
        }
    }

    override var transaction: Transaction?
        get() = transactions.get()
        set(value) {
            val ending = transactions.get()
            transactions.set(value)
            if (value == null && ending != null) closeConnection(ending.connection)
        }

    private fun open(): Connection = DriverManager.getConnection(url, properties)

    override fun getConnection(): Connection = shared ?: synchronized(idle) { idle.removeLastOrNull() } ?: open()

    override fun closeConnection(connection: Connection) {
        if (transaction != null || connection === shared) return
        if (broken.remove(connection)) {
            discard(connection)
            return
        }
        val kept = synchronized(idle) { (!closed).also { if (it) idle.addLast(connection) } }
        if (!kept) discard(connection)
    }

    override fun close() {
        val connections =
            synchronized(idle) {
                closed = true
                idle.toList().also { idle.clear() }
            }
        connections.forEach(::discard)
        shared?.let(::discard)
    }

    private fun discard(connection: Connection) {
        statements.remove(connection)?.values?.forEach { it.statement.close() }
        connection.close()
    }

    override fun Connection.beginTransaction() {
        prepareStatement("BEGIN TRANSACTION").use(PreparedStatement::execute)
    }

    override fun Connection.endTransaction() {
        try {
            prepareStatement("END TRANSACTION").use(PreparedStatement::execute)
        } catch (failed: SQLException) {
            // SQLite keeps the transaction open when it can't commit (another connection is reading, say), and SQLDelight hands
            // the connection back regardless. Rolled back, it is as good as new; if even that fails, it is never used again.
            try {
                rollbackTransaction()
            } catch (_: SQLException) {
                broken += this
            }
            throw failed
        }
    }

    override fun Connection.rollbackTransaction() {
        prepareStatement("ROLLBACK TRANSACTION").use(PreparedStatement::execute)
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        val [connection, onClose] = connectionAndClose()
        try {
            return QueryResult.Value(
                withStatement(connection, identifier, sql, binders) { statement ->
                    if (statement.execute()) 0L else statement.updateCount.toLong()
                },
            )
        } finally {
            onClose()
        }
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        val [connection, onClose] = connectionAndClose()
        try {
            return withStatement(connection, identifier, sql, binders) { statement ->
                statement.executeQuery().use { mapper(JdbcCursor(it)) }
            }
        } finally {
            onClose()
        }
    }

    private fun <R> withStatement(
        connection: Connection,
        identifier: Int?,
        sql: String,
        binders: (SqlPreparedStatement.() -> Unit)?,
        body: (PreparedStatement) -> R,
    ): R {
        if (identifier == null) {
            return connection.prepareStatement(sql).use { statement ->
                bind(statement, binders)
                body(statement)
            }
        }
        val kept = statements.getOrPut(connection) { mutableMapOf() }
        // The identifier is a hash of the SQL, so a different SQL under one is a collision, and gets its own statement.
        val entry =
            kept[identifier]?.takeIf { it.sql == sql } ?: run {
                kept.remove(identifier)?.statement?.close()
                Kept(sql, connection.prepareStatement(sql)).also { kept[identifier] = it }
            }
        bind(entry.statement, binders)
        return body(entry.statement)
    }

    private fun bind(
        statement: PreparedStatement,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ) {
        // A kept statement still holds the last parameters, which a binder that skips one would otherwise inherit.
        statement.clearParameters()
        if (binders != null) JdbcPreparedStatement(statement).binders()
    }

    private class Kept(
        val sql: String,
        val statement: PreparedStatement,
    )

    override fun addListener(
        vararg queryKeys: String,
        listener: Query.Listener,
    ) {
        synchronized(listeners) { queryKeys.forEach { listeners.getOrPut(it) { linkedSetOf() } += listener } }
    }

    override fun removeListener(
        vararg queryKeys: String,
        listener: Query.Listener,
    ) {
        synchronized(listeners) { queryKeys.forEach { listeners[it]?.remove(listener) } }
    }

    override fun notifyListeners(vararg queryKeys: String) {
        val notified = synchronized(listeners) { queryKeys.flatMap { listeners[it].orEmpty() }.toSet() }
        notified.forEach(Query.Listener::queryResultsChanged)
    }
}

private const val BUSY_PAUSE_MILLIS = 100
private const val ALL_PAGES = -1
