package com.moneymanager.screens.cli

import co.touchlab.kermit.Logger
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.mordant.table.table
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.strategy.OpenedFile
import com.moneymanager.core.strategy.RowResult
import com.moneymanager.core.strategy.RowTrace
import com.moneymanager.core.strategy.Sample
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.StoredStrategy
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyException
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.accountOf
import com.moneymanager.core.strategy.amountInWords
import com.moneymanager.core.strategy.inWords
import com.moneymanager.core.strategy.rowResults
import com.moneymanager.files.expandTilde
import com.moneymanager.files.isRegularFile
import com.moneymanager.files.readBytes
import com.moneymanager.files.readText
import kotlinx.io.files.Path
import kotlinx.serialization.Serializable

@Serializable
internal data class TriedLineJson(
    val name: String,
    val account: String,
    val amount: String,
)

/** A record of the file. Its [rules] say which rule gave each part, counted from 1 as the editor counts them. */
@Serializable
internal data class TriedRecordJson(
    val number: Int,
    val rows: List<String>,
    val time: String,
    val description: String,
    val lines: List<TriedLineJson>,
    val rules: Map<String, Int>,
)

/** A row that made no record. */
@Serializable
internal data class TriedRowJson(
    val row: String,
    val result: String,
    val reason: String,
    val rules: List<Int>,
)

@Serializable
internal data class TriedJson(
    val strategy: String,
    /** Whether the strategy recognises the file. It is read with it either way. */
    val fits: Boolean,
    val records: List<TriedRecordJson>,
    val otherRows: List<TriedRowJson>,
)

/** `mm try-strategy`: reads a file with one strategy, says which rule gave what, and saves nothing. */
internal class TryStrategyCommand : SuspendingCliktCommand(name = "try-strategy") {
    private val runtime by requireObject<CliRuntime>()
    private val file by argument("FILE", help = "The file to read")
    private val name by option("--strategy", help = "The name of a strategy of the database")
    private val strategyFile by option("--strategy-file", help = "A strategy as a file, in place of --strategy")

    override fun help(context: Context): String =
        """
        Read a file with one strategy and show each record with the rules that gave its parts.

        Rules are numbered from 1, as the strategy editor numbers them. Nothing is saved.
        """.trimIndent()

    override suspend fun run() {
        if ((name == null) == (strategyFile == null)) throw UsageError("Give --strategy NAME or --strategy-file PATH")
        val path = existing(file)
        val strategy = strategyFile?.let { read(existing(it)) } ?: stored(checkNotNull(name))
        val sample =
            try {
                OpenedFile(SourceFile(path.name, readBytes(path))).sample(strategy)
            } catch (e: IllegalArgumentException) {
                refuse(e, "The file can't be read")
            } catch (e: UnsupportedOperationException) {
                refuse(e, "This kind of file can't be read here")
            }
        runtime.output.emit(tried(strategy, sample), TriedJson.serializer()) { value ->
            table {
                header { row("Row", "Time", "Description", "Lines", "Rules") }
                body {
                    value.records.forEach { record ->
                        row(
                            record.rows.joinToString(),
                            record.time,
                            record.description,
                            record.lines.joinToString("\n") { "${it.name}: ${it.account} ${it.amount}".trim() },
                            record.rules.entries.joinToString("\n") { "${it.key}: ${it.value}" },
                        )
                    }
                    value.otherRows.forEach { other ->
                        row(other.row, "", "${other.result}: ${other.reason}".trimEnd(' ', ':'), "", other.rules.joinToString())
                    }
                }
            }
        }
    }

    private fun existing(typed: String): Path {
        val path = Path(expandTilde(typed))
        if (!isRegularFile(path)) throw UsageError("No such file: $typed")
        return path
    }

    private fun read(path: Path): Strategy =
        try {
            StrategyJson.read(readText(path))
        } catch (e: StrategyException) {
            refuse(e, e.problems.joinToString("\n"))
        }

    private suspend fun stored(wanted: String): Strategy {
        val stored = runtime.database.use { ledger -> StrategyFiles(ledger.database).stored() }
        return when (val found = stored.firstOrNull { it.name == wanted }) {
            is StoredStrategy.Readable -> found.strategy
            is StoredStrategy.Unreadable -> throw UsageError("""The strategy "$wanted" can't be read: ${found.problems.joinToString()}""")
            null -> throw UsageError("""No strategy called "$wanted". There are: ${stored.joinToString { it.name }}""")
        }
    }
}

private val logger = Logger.withTag("TryStrategyCommand")

/** A file that can't be used is said in words; the log has the rest. */
private fun refuse(
    cause: Exception,
    otherwise: String,
): Nothing {
    logger.i(cause) { "Couldn't try the strategy" }
    throw UsageError(cause.message?.takeIf { cause !is StrategyException } ?: otherwise)
}

private fun tried(
    strategy: Strategy,
    sample: Sample,
): TriedJson {
    val output = sample.output
    val trace = checkNotNull(output.trace)
    val sheets = sample.sheets
    val rows = sheets.flatMap { it.cells.keys }.sortedWith(compareBy({ it.sheet }, { it.row }))

    // Rows are numbered from 1, as a spreadsheet numbers them.
    fun name(row: SourceRow): String {
        val sheet = sheets.firstOrNull { row in it.cells }?.name
        return if (sheets.size > 1) "$sheet ${row.row + 1}" else "${row.row + 1}"
    }

    fun traceOf(row: SourceRow): RowTrace? = trace.rows.firstOrNull { row in it.rows }
    val records =
        output.records.mapIndexed { index, record ->
            val traced = trace.records.getOrNull(index)
            val parts =
                traced
                    ?.rows
                    .orEmpty()
                    .flatMap { trace.rows[it].parts.entries }
            val lines =
                record.lines.mapIndexed { at, line ->
                    TriedLineJson(
                        traced?.lines?.getOrNull(at) ?: "line ${at + 1}",
                        record.accountOf(line)?.inWords().orEmpty(),
                        line.amountInWords(),
                    )
                }
            val from = traced?.rows?.flatMap { trace.rows[it].rows } ?: record.lines.flatMap { it.rows }
            TriedRecordJson(
                index + 1,
                from.distinct().map(::name),
                record.time.inWords(),
                record.description,
                lines,
                // A part is that of the first row that has it.
                parts.reversed().associate { it.key to it.value + 1 },
            )
        }
    val others =
        output.rowResults(rows).mapNotNull { [row, result] ->
            val said =
                when (result) {
                    is RowResult.Read -> return@mapNotNull null
                    is RowResult.LeftOut -> "left out" to result.reason
                    is RowResult.Unreadable -> "unreadable" to result.reason
                    RowResult.Nothing -> "nothing" to ""
                }
            val applied =
                traceOf(row)
                    ?.applied
                    .orEmpty()
                    .map { it + 1 }
            TriedRowJson(name(row), said.first, said.second, applied)
        }
    return TriedJson(strategy.name, sample.fits, records, others)
}
