package com.moneymanager.screens.cli

import co.touchlab.kermit.Logger
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.command.parse
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.PrintHelpMessage
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.obj
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.enum
import com.moneymanager.terminal.StderrRegion
import com.moneymanager.terminal.TasksInterruptedException
import kotlinx.coroutines.CancellationException

private val logger = Logger.withTag("MmCommand")

/** What every subcommand gets from the root: the parsed global options and what they lead to. */
internal class CliRuntime(
    val output: Output,
    val console: Console,
    val database: CliDatabase,
    val version: String,
)

/** `mm`: global options, then a subcommand. */
internal class MmCommand(
    private val platform: CliPlatform = CliPlatform.system(),
) : SuspendingCliktCommand(name = "mm") {
    private val db by option("--db", metavar = "PATH", help = "Database file (default: the one opened last)")
    private val format by option(
        "--format",
        help = "Output format (default: table in a terminal, json when stdout is redirected)",
    ).enum<OutputFormat> { it.name.lowercase() }
    private val quiet by option("--quiet", "-q", help = "Print only the result and errors").flag()
    private val verbose by option("--verbose", "-v", help = "Also print debug logs to stderr").flag()

    init {
        subcommands(
            VersionCommand(),
            StatusCommand(platform.settings),
            AccountsCommand(),
            BalancesCommand(),
            TransactionsCommand(),
            TransactionCommand(),
            PeopleCommand(),
            StrategiesCommand(),
            ImportDirsCommand(),
            SqlCommand(),
            PdfLinesCommand(),
        )
    }

    override fun help(context: Context): String =
        """
        Money Manager on the command line.

        Exit codes: 0 ok, 1 error, 2 usage, 3 partial failure or needs attention, 130 interrupted (Ctrl-C).
        """.trimIndent()

    override suspend fun run() {
        // One region owns stderr, so logs and messages print around any live progress.
        val stderr = StderrRegion { terminal.rawPrint(it, stderr = true) }
        installCliLogging(stderr, verbose, quiet, platform.logFile())
        val console = Console(stderr, quiet)
        val resolvedFormat = format ?: if (terminal.terminalInfo.outputInteractive) OutputFormat.TABLE else OutputFormat.JSON
        currentContext.obj =
            CliRuntime(
                output = Output(terminal, resolvedFormat, console::warn),
                console = console,
                database = CliDatabase(platform, db),
                version = platform.version,
            )
    }

    /** Parses [argv], runs the command and returns the exit code (see [ExitCodes]); errors are printed to stderr. */
    suspend fun execute(argv: List<String>): Int =
        try {
            parse(argv)
            ExitCodes.OK
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CliktError) {
            echoFormattedHelp(error)
            exitCodeFor(error)
        } catch (interrupted: TasksInterruptedException) {
            logger.i(interrupted) { "mm interrupted" }
            ExitCodes.INTERRUPTED
        } catch (expected: Exception) {
            logger.i(expected) { "mm failed" }
            terminal.rawPrint("Error: ${expected.message ?: expected}\n", stderr = true)
            ExitCodes.ERROR
        }

    private companion object {
        // Clikt reports usage errors with status 1; mm documents 2.
        fun exitCodeFor(error: CliktError): Int =
            when (error) {
                is UsageError -> ExitCodes.USAGE
                is PrintHelpMessage -> if (error.error) ExitCodes.USAGE else error.statusCode
                else -> error.statusCode
            }
    }
}
