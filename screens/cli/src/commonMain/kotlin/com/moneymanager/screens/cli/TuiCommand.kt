package com.moneymanager.screens.cli

import co.touchlab.kermit.Logger
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.core.terminal
import com.moneymanager.computername.computersName
import com.moneymanager.core.cloud.CloudAccount
import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.core.strategy.Catalogue
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.sources.FolderSources
import com.moneymanager.pages.wizard.AppFolderPlaces
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleOAuthDefaults
import com.moneymanager.screens.terminal.DialogPrompter
import com.moneymanager.screens.terminal.NotATerminalException
import com.moneymanager.screens.terminal.OpenDatabase
import com.moneymanager.screens.terminal.TerminalController
import com.moneymanager.screens.terminal.TerminalHost
import com.moneymanager.screens.terminal.runTerminal
import com.moneymanager.terminal.StderrRegion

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
    private val platform = runtime.platform

    override suspend fun withDatabase(
        location: String?,
        prompter: DialogPrompter,
        use: suspend (OpenDatabase) -> Unit,
    ): String? {
        val database = runtime.database
        val before = database.problem
        val printSignIn: (String) -> Unit = { prompter.inform("Sign in to Google", it) }
        database.session(at = location, prompter = prompter, printSignIn = printSignIn) { session ->
            val browser = platform.browser(runtime.noBrowser, true, printSignIn)
            use(
                OpenDatabase(
                    session.databases,
                    session.cloud,
                    session.vault,
                    DeviceMemory(platform.settings()),
                    platform::device,
                    platform.http,
                    { ledger, device ->
                        val drive = platform.driveFolder(session.vault, browser)
                        FolderScanner(ledger.database, platform.localFolder, drive, device)
                    },
                    FolderSources(platform.localFolder, platform.driveFolder(session.vault, browser)),
                    { session.unlockCloud() },
                    CloudAccount(GOOGLE_DRIVE_PROVIDER_ID).takeIf { GoogleOAuthDefaults.isConfigured },
                    platform.cloud(session.vault, browser),
                    { Catalogue(platform.http()) },
                    AppFolderPlaces,
                    computersName(),
                ),
            )
        }
        return database.problem.takeIf { it != before }
    }

    override fun suggested(): String = defaultDatabaseFile().toString()
}
