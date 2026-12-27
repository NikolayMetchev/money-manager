package com.moneymanager.cli

import co.touchlab.kermit.Logger
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.core.terminal
import com.moneymanager.session.defaultDatabaseFile
import com.moneymanager.terminal.StderrRegion
import com.moneymanager.tui.DialogPrompter
import com.moneymanager.tui.NotATerminalException
import com.moneymanager.tui.OpenDatabase
import com.moneymanager.tui.TerminalController
import com.moneymanager.tui.TerminalHost
import com.moneymanager.tui.runTerminal

/** `mm tui`: the full-screen terminal, over the database and with the rules of every other command. */
internal class TuiCommand : SuspendingCliktCommand(name = "tui") {
    private val runtime by requireObject<CliRuntime>()

    override fun help(context: Context): String = "Browse the database full screen, add files and keep the cloud copy"

    override suspend fun run() {
        // Stdin with the password isn't a person, and a redirected terminal can't be drawn on.
        if (!runtime.console.interactive || !terminal.terminalInfo.outputInteractive) {
            throw UsageError(
                "mm tui needs a terminal, so it can't be used with --vault-password-stdin: " +
                    "set ${Console.VAULT_PASSWORD_ENV} instead",
            )
        }
        // A log line on stderr would tear the screen; the log file still gets them.
        installCliLogging(StderrRegion {}, verbose = false, quiet = true, logFile = runtime.platform.logFile())
        try {
            runTerminal(TerminalController(CliTerminalHost(runtime)))
        } catch (notATerminal: NotATerminalException) {
            Logger.withTag("TuiCommand").i(notATerminal) { "No terminal" }
            throw UsageError("mm tui needs a terminal: stdin and stdout must not be redirected")
        }
    }
}

internal class CliTerminalHost(
    private val runtime: CliRuntime,
) : TerminalHost {
    override suspend fun withDatabase(
        location: String?,
        prompter: DialogPrompter,
        use: suspend (OpenDatabase) -> Unit,
    ): String? {
        val database = runtime.database
        val before = database.problem
        val printSignIn: (String) -> Unit = { prompter.inform("Sign in to Google", it) }
        database.session(at = location, prompter = prompter, printSignIn = printSignIn) { session ->
            use(OpenDatabase(session.app) { session.unlockCloud() })
        }
        return database.problem.takeIf { it != before }
    }

    override fun suggested(): String = defaultDatabaseFile().toString()
}
