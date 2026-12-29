package com.moneymanager.cli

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
import com.github.ajalt.clikt.parameters.options.nullableFlag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.enum
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.database.LedgerLockedException
import com.moneymanager.session.REVIEW_RULES
import com.moneymanager.session.UPDATE_APP
import com.moneymanager.tasks.TaskManager
import com.moneymanager.terminal.ProgressMode
import com.moneymanager.terminal.StderrRegion
import com.moneymanager.terminal.TaskProgressRenderer
import com.moneymanager.terminal.TasksInterruptedException
import kotlinx.coroutines.CancellationException

private val logger = Logger.withTag("MmCommand")

/** What every subcommand gets from the root: the parsed global options and what they lead to. */
internal class CliRuntime(
    val output: Output,
    val console: Console,
    val database: CliDatabase,
    val version: String,
    val platform: CliPlatform,
    val noBrowser: Boolean,
    private val progress: TaskProgressRenderer,
) {
    /**
     * Runs [block] while showing the tasks it starts on [manager] on stderr: bars in a terminal, lines otherwise,
     * nothing with `--quiet`. Ctrl-C cancels them and exits with [ExitCodes.INTERRUPTED].
     */
    suspend fun <T> withProgress(
        manager: TaskManager,
        block: suspend () -> T,
    ): T = progress.render(manager, block)
}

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
    private val vaultPasswordStdin by option(
        "--vault-password-stdin",
        help = "Read the password of the credentials file from the first line of stdin (or set ${Console.VAULT_PASSWORD_ENV})",
    ).flag()
    private val noBrowser by option("--no-browser", help = "Print the Google sign-in address instead of opening a browser").flag()
    private val hydrate by option("--hydrate", help = "Cloud database: download the cloud copy before running").flag()
    private val push by option("--push", help = "Cloud database: upload changes afterwards (default: ask in a terminal)")
        .nullableFlag("--no-push")
    private val keepLocal by option("--keep-local", help = "Cloud database: keep it on this device afterwards (default)")
        .nullableFlag("--drop-local")

    private var opened: CliDatabase? = null

    init {
        subcommands(
            VersionCommand(),
            StatusCommand(platform.settings),
            AccountsCommand(),
            BalancesCommand(),
            ChecksCommand(),
            HistoryCommand(),
            TransactionsCommand(),
            TransactionCommand(),
            PeopleCommand(),
            StrategiesCommand(),
            ImportDirsCommand(),
            SqlCommand(),
            PdfLinesCommand(),
            TryStrategyCommand(),
            ImportCommand(),
            DownloadCommand(),
            UploadCommand(),
            UnlockCommand(),
            TuiCommand(),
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
        val console = Console(terminal, currentContext.readEnvvar, vaultPasswordStdin, quiet, stderr)
        val resolvedFormat = format ?: if (terminal.terminalInfo.outputInteractive) OutputFormat.TABLE else OutputFormat.JSON
        val database = CliDatabase(platform, db, CloudOptions(hydrate, push, keepLocal, noBrowser), console)
        opened = database
        currentContext.obj =
            CliRuntime(
                output = Output(terminal, resolvedFormat, console::warn),
                console = console,
                database = database,
                version = platform.version,
                platform = platform,
                noBrowser = noBrowser,
                progress =
                    TaskProgressRenderer(
                        mode = ProgressMode.of(quiet, platform.stderrIsTerminal(), currentContext.readEnvvar),
                        region = stderr,
                        width = { terminal.updateSize().width },
                        interrupts = platform.interrupts,
                    ),
            )
    }

    /** Parses [argv], runs the command and returns the exit code (see [ExitCodes]); errors are printed to stderr. */
    suspend fun execute(argv: List<String>): Int =
        try {
            parse(argv)
            closingProblem() ?: ExitCodes.OK
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: CliktError) {
            echoFormattedHelp(error)
            val _ = closingProblem()
            exitCodeFor(error)
        } catch (interrupted: TasksInterruptedException) {
            logger.i(interrupted) { "mm interrupted" }
            ExitCodes.INTERRUPTED
        } catch (locked: LedgerLockedException) {
            val action =
                when (locked.message) {
                    REVIEW_RULES -> " Run `mm tui` with this database and accept the report."
                    UPDATE_APP -> ""
                    else -> " Run `mm download`, then try again."
                }
            report(locked, "${locked.message}$action")
            ExitCodes.NEEDS_ATTENTION
        } catch (locked: CredentialVaultLockedException) {
            report(locked, "The credentials file is locked")
            ExitCodes.NEEDS_ATTENTION
        } catch (expected: Exception) {
            report(expected, expected.message ?: expected.toString())
            ExitCodes.ERROR
        }

    private fun closingProblem(): Int? =
        opened?.problem?.let {
            terminal.rawPrint("Error: $it\n", stderr = true)
            ExitCodes.NEEDS_ATTENTION
        }

    private fun report(
        failure: Exception,
        message: String,
    ) {
        logger.i(failure) { "mm failed" }
        terminal.rawPrint("Error: $message\n", stderr = true)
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
