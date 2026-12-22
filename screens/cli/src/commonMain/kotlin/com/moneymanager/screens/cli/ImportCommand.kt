package com.moneymanager.screens.cli

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.enum
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.imports.ImportOutcome
import com.moneymanager.core.imports.ImportRun
import com.moneymanager.core.imports.Replaced
import com.moneymanager.core.imports.addFolders
import com.moneymanager.core.imports.download
import com.moneymanager.core.imports.readAgain
import com.moneymanager.core.queries.FolderEntry
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.core.strategy.StoredStrategy
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** `mm import`: add what the folders hold, download from connections, and read files again. */
internal class ImportCommand : SuspendingCliktCommand(name = "import") {
    init {
        subcommands(ImportDirectoriesCommand(), ImportApisCommand(), ImportEverythingCommand(), ReadAgainCommand())
    }

    override fun help(context: Context): String =
        """
        Add new files, download from connections, and read files again.

        Prints what became of each folder, file and connection. Whatever only a person can settle (a file that no
        strategy fits, a connection to sign in to again) is listed under needsAttention and exits with 3, as does any
        failure; mm never guesses.
        """.trimIndent()

    override suspend fun run() = Unit
}

private fun SuspendingCliktCommand.folderOption() = option("--dir", metavar = "NAME", help = "Only this folder (repeatable)").multiple()

private fun SuspendingCliktCommand.replacedOption() =
    option(
        "--replaced",
        help =
            "When a newer file takes the place of one and transactions would disappear: keep both or remove the old one. " +
                "By default the new file is left out and listed",
    ).enum<ReplacedChoice> { it.name.lowercase() }

private fun SuspendingCliktCommand.fullOption() = option("--force-full", help = "Download everything again, not only what is new").flag()

internal enum class ReplacedChoice(
    val replaced: Replaced,
) {
    KEEP(Replaced.KEEP_BOTH),
    REMOVE(Replaced.REMOVE_OLD),
}

internal class ImportDirectoriesCommand : SuspendingCliktCommand(name = "dirs") {
    private val runtime by requireObject<CliRuntime>()
    private val dirs by folderOption()
    private val replaced by replacedOption()

    override fun help(context: Context): String = "Add what is new in the import folders, on this device and on Google Drive"

    override suspend fun run() {
        runtime.import(folderNames = dirs) { it.addFolders(replaced) }
    }
}

internal class ImportApisCommand : SuspendingCliktCommand(name = "apis") {
    private val runtime by requireObject<CliRuntime>()
    private val strategies by option("--strategy", metavar = "NAME", help = "Only this strategy's connections (repeatable)")
        .multiple()
    private val full by fullOption()

    override fun help(context: Context): String = "Download from every connection and read what came"

    override suspend fun run() {
        runtime.import(strategyNames = strategies) { it.download(full) }
    }
}

internal class ImportEverythingCommand : SuspendingCliktCommand(name = "all") {
    private val runtime by requireObject<CliRuntime>()
    private val replaced by replacedOption()
    private val full by fullOption()

    override fun help(context: Context): String = "Both `import dirs` and `import apis`"

    override suspend fun run() {
        runtime.import {
            it.addFolders(replaced)
            it.download(full)
        }
    }
}

internal class ReadAgainCommand : SuspendingCliktCommand(name = "read-again") {
    private val runtime by requireObject<CliRuntime>()
    private val dirs by folderOption()

    override fun help(context: Context): String =
        """
        Read the stored files again with the strategies as they are now.

        Each keeps the strategy and the account it had, and only what changed is written: what a person decided stays.
        """.trimIndent()

    override suspend fun run() {
        runtime.import(folderNames = dirs) { it.readAgain(onlyThose = dirs.isNotEmpty()) }
    }
}

/** What one `import` command does its work with. */
private class Importing(
    private val runtime: CliRuntime,
    private val session: CliSession,
    private val run: ImportRun,
    private val scope: TaskScope,
    /** The folders that were asked for, or all of them. */
    private val folders: List<FolderEntry>,
    /** The strategies that were asked for, and empty for all. */
    private val strategies: Set<String>,
) {
    private val ledger: Ledger get() = session.ledger

    suspend fun addFolders(replaced: ReplacedChoice?) {
        val platform = runtime.platform
        val browser = platform.browser(runtime.noBrowser, runtime.console.interactive, runtime.console::error)
        val scanner = FolderScanner(ledger.database, platform.localFolder, platform.driveFolder(session.vault, browser))
        run.addFolders(scope, scanner, folders, device(), replaced?.replaced ?: Replaced.ASK)
    }

    suspend fun download(full: Boolean) {
        run.download(scope, session.vault, runtime.platform.http(), strategies, full)
    }

    suspend fun readAgain(onlyThose: Boolean) {
        run.readAgain(scope, folders.takeIf { onlyThose })
    }

    // The desktop app gives an installation its value and its place in the database, when it first adds a folder on its
    // disk: without them no folder on a disk is this device's.
    private suspend fun device(): Long? {
        val kept = runtime.platform.settings().getString(INSTALLATION_KEY) ?: return null
        val installation = runCatching { Json.decodeFromString(String.serializer(), kept) }.getOrNull() ?: return null
        return ledger.database.importFoldersQueries
            .deviceByInstallation(installation)
            .awaitAsOneOrNull()
            ?.id
    }
}

internal const val INSTALLATION_KEY = "v2.device.installation"

/** The ones [names] pick from [all], ignoring case, or all of them when [names] is empty. */
internal fun <T> resolve(
    all: List<T>,
    names: List<String>,
    what: String,
    name: (T) -> String,
): List<T> {
    if (names.isEmpty()) return all
    return names.distinct().map { wanted ->
        val matches = all.filter { name(it).equals(wanted, ignoreCase = true) }
        when (matches.size) {
            1 -> matches.single()
            0 -> throw UsageError("No $what is named '$wanted'. Known: ${all.map(name).sorted().joinToString().ifEmpty { "none" }}")
            else -> throw UsageError("${matches.size} of the ${what}s are named '$wanted'; rename one so that it can be picked")
        }
    }
}

private suspend fun CliSession.apiStrategies(names: List<String>): Set<String> {
    if (names.isEmpty()) return emptySet()
    val apis =
        StrategyFiles(ledger.database)
            .stored()
            .filterIsInstance<StoredStrategy.Readable>()
            .filter { it.strategy.api != null }
            .map { it.name }
    return resolve(apis, names, "API strategy") { it }.toSet()
}

/** Runs [work] as a task with progress, prints what came of it, and exits with 3 if anything is left to a person. */
private suspend fun CliRuntime.import(
    folderNames: List<String> = emptyList(),
    strategyNames: List<String> = emptyList(),
    work: suspend (Importing) -> Unit,
) {
    val outcome = runImport(folderNames, strategyNames, work)
    output.emit(outcome.toJson(), ImportJson.serializer(), table = ::importTable)
    if (outcome.attention.isNotEmpty()) {
        outcome.attention.forEach { console.error("${it.subject}: ${it.reason}") }
        needsAttention("${outcome.attention.size} item(s) need attention; see above.")
    }
}

private suspend fun CliRuntime.runImport(
    folderNames: List<String>,
    strategyNames: List<String>,
    work: suspend (Importing) -> Unit,
): ImportOutcome =
    database.session { session ->
        val run = ImportRun.start(session.ledger)
        // Names are looked up before any task starts, so that a mistyped one is only a usage error.
        val folders = resolve(SetupQueries(session.ledger.database).folders(), folderNames, "import folder") { it.name }
        val strategies = session.apiStrategies(strategyNames)
        coroutineScope {
            val manager = TaskManager(this)
            val done = CompletableDeferred<ImportOutcome>()
            withProgress(manager) {
                manager.start("import", "Import", "Starting") {
                    runCatchingCancellable {
                        work(Importing(this@runImport, session, run, this, folders, strategies))
                        done.complete(run.outcome())
                    }.onFailure {
                        done.completeExceptionally(it)
                        throw it
                    }
                    "Done"
                }
                done.await()
            }
        }
    }
