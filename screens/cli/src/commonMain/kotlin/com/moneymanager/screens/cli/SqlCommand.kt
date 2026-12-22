package com.moneymanager.screens.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.optional
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.restrictTo
import com.github.ajalt.mordant.table.table
import com.moneymanager.core.db.InvalidSqlException
import com.moneymanager.core.db.runReadOnlySql
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

@Serializable
internal data class SqlResultJson(
    val columns: List<String>,
    val rows: List<List<JsonElement>>,
    val truncated: Boolean,
)

/** `mm sql`: one read-only SQL statement straight against the database, for debugging. */
internal class SqlCommand : SuspendingCliktCommand(name = "sql") {
    private val runtime by requireObject<CliRuntime>()
    private val sql by argument("SQL", help = "One SELECT statement; omit it, or pass -, to read it from stdin").optional()
    private val limit by option("--limit", metavar = "N", help = "At most N rows (default $DEFAULT_LIMIT, 0 for all)")
        .int()
        .restrictTo(min = 0)
        .default(DEFAULT_LIMIT)

    override fun help(context: Context): String =
        """
        Run one read-only SQL statement (SELECT, WITH … SELECT or VALUES) against the database.

        Anything that would change the database is refused.
        """.trimIndent()

    override suspend fun run() {
        // With --vault-password-stdin the first line is the password, not SQL.
        runtime.console.suppliedVaultPassword()
        val statement = sql?.takeUnless { it == "-" } ?: readStdin()
        val result =
            try {
                runtime.database.use(dropRestoredCopy = true) { ledger -> ledger.runReadOnlySql(statement, limit.takeIf { it > 0 }) }
            } catch (expectedInvalid: InvalidSqlException) {
                throw UsageError(expectedInvalid.message)
            }
        val json = SqlResultJson(result.columns, result.rows, result.truncated)
        runtime.output.emit(json, SqlResultJson.serializer()) { value ->
            table {
                header { row(*value.columns.toTypedArray()) }
                body { value.rows.forEach { cells -> row(*cells.map { it.display() }.toTypedArray()) } }
            }
        }
        if (result.truncated) runtime.console.warn("Stopped at $limit rows; rerun with --limit 0 for all of them")
    }

    private fun readStdin(): String = generateSequence { terminal.readLineOrNull(hideInput = false) }.joinToString("\n")

    private fun JsonElement.display(): String =
        when (this) {
            JsonNull -> "NULL"
            is JsonPrimitive -> content
            else -> toString()
        }

    private companion object {
        const val DEFAULT_LIMIT = 1000
    }
}
