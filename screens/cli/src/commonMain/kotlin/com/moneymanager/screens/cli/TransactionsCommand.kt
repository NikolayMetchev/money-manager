package com.moneymanager.screens.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.options.convert
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.restrictTo
import com.github.ajalt.mordant.rendering.TextAlign
import com.github.ajalt.mordant.table.table
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.AssetRef
import com.moneymanager.core.queries.MAX_PAGE_ROWS
import com.moneymanager.core.queries.PageAnchor
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionPosition
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.core.queries.parseDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

private const val AMOUNT_COLUMN = 3
private const val BALANCE_COLUMN = 4

@Serializable
internal data class TransactionJson(
    val id: Long,
    /** `YYYY-MM-DD`. */
    val date: String,
    val description: String,
    /** Why it didn't happen, or null. It is listed and never counted. */
    val voidReason: String?,
    /** When one account is listed, its own amounts come first. */
    val legs: List<LegJson>,
)

/** `mm transactions`: newest first, a page at a time, of all accounts or of one with the balance after each row. */
internal class TransactionsCommand : SuspendingCliktCommand(name = "transactions") {
    private val runtime by requireObject<CliRuntime>()
    private val account by accountRefOption()
    private val from by option("--from", metavar = "DATE", help = "From this date (YYYY-MM-DD)").convert { date(it) }
    private val to by option("--to", metavar = "DATE", help = "Up to and including this date").convert { date(it) }
    private val asset by option("--asset", metavar = "SYMBOL|ID", help = "Only this asset").convert { assetRef(it) }
    private val limit by option("--limit", metavar = "N", help = "Rows per page, up to $MAX_PAGE_ROWS (default $DEFAULT_LIMIT)")
        .int()
        .restrictTo(1..MAX_PAGE_ROWS)
        .default(DEFAULT_LIMIT)
    private val cursor by option("--cursor", help = "Continue from a previous page's nextCursor (repeat the other options)")
        .convert { value -> runCatching { TransactionPosition.decode(value) }.getOrElse { fail(it.message.orEmpty()) } }

    override fun help(context: Context): String = "List transactions, newest first; with --account, with its running balance"

    override suspend fun run() {
        val [rows, next] =
            runtime.database.use { ledger ->
                val database = ledger.database
                val key =
                    account?.let { ref ->
                        val snapshot = AccountQueries(database).snapshot()
                        resolvingNames { snapshot.resolveAccount(ref) }.account.key
                    }
                val filter = TransactionFilter(key, from, to, asset?.let { resolveAsset(database, it) })
                val anchor = cursor?.let { PageAnchor.Older(it) } ?: PageAnchor.Newest
                val page = TransactionQueries(database).page(filter, limit, anchor)
                page.rows.map { row ->
                    TransactionJson(row.id, row.date, row.description, row.voidReason, row.legs.map { it.toJson() })
                } to page.older?.encode()
            }
        runtime.output.emit(rows, ListSerializer(TransactionJson.serializer()), next) { transactions ->
            table {
                column(AMOUNT_COLUMN) { align = TextAlign.RIGHT }
                column(BALANCE_COLUMN) { align = TextAlign.RIGHT }
                header { row("Id", "Date", "Account", "Amount", "Balance", "Description") }
                body {
                    transactions.forEach { transaction ->
                        row(
                            transaction.id,
                            transaction.date,
                            transaction.legs.joinToString("\n") { it.account },
                            transaction.legs.joinToString("\n") { "${it.amount} ${it.asset}" },
                            transaction.legs.joinToString("\n") { it.balanceAfter.orEmpty() },
                            transaction.description +
                                transaction.voidReason?.let { "\nDidn't happen: $it" }.orEmpty(),
                        )
                    }
                }
            }
        }
    }

    private suspend fun resolveAsset(
        database: MoneyManagerDatabase,
        ref: AssetRef,
    ): AssetKey =
        when (ref) {
            is AssetRef.Key -> {
                ref.key
            }

            is AssetRef.Symbol -> {
                val known = SetupQueries(database).assets().filter { it.symbol.equals(ref.symbol, ignoreCase = true) }
                if (known.size > 1) {
                    val candidates = known.joinToString { "${it.name} (id ${it.id})" }
                    throw UsageError("Several assets are '${ref.symbol}': $candidates")
                }
                known.singleOrNull()?.let { AssetKey.Linked(it.id) }
                    // An asset that amounts only name.
                    ?: AccountQueries(database)
                        .snapshot()
                        .availableAssets
                        .firstOrNull { it.symbol.equals(ref.symbol, ignoreCase = true) }
                        ?.key
                    ?: throw UsageError("No asset is '${ref.symbol}'")
            }
        }

    private fun date(value: String) =
        try {
            parseDate(value)
        } catch (expectedInvalid: IllegalArgumentException) {
            throw UsageError(expectedInvalid.message)
        }

    private companion object {
        const val DEFAULT_LIMIT = 100
    }
}
