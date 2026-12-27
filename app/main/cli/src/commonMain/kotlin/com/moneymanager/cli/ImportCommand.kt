package com.moneymanager.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.enum
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.csvimporter.serverOf
import com.moneymanager.database.Ledger
import com.moneymanager.importdirectory.Adding
import com.moneymanager.importdirectory.ImportOutcome
import com.moneymanager.importdirectory.ImportRun
import com.moneymanager.importdirectory.Replaced
import com.moneymanager.importdirectory.ServerAgreement
import com.moneymanager.importdirectory.agree
import com.moneymanager.importdirectory.confirm
import com.moneymanager.importdirectory.prepareDownloads
import com.moneymanager.importdirectory.prepareFolders
import com.moneymanager.importdirectory.prepareReadAgain
import com.moneymanager.importdirectory.previewToSaveAtOnce
import com.moneymanager.query.FolderEntry
import com.moneymanager.query.SetupQueries
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.tasks.TaskManager
import com.moneymanager.tasks.TaskScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope

/** `mm import`: add what the folders hold, download from connections, and read files again. */
internal class ImportCommand : SuspendingCliktCommand(name = "import") {
    init {
        subcommands(ImportDirectoriesCommand(), ImportApisCommand(), ImportEverythingCommand(), ReadAgainCommand())
    }

    override fun help(context: Context): String =
        """
        Add new files, download from connections, and read files again.

        Prints what became of each folder, file and connection. Whatever only a person can settle (a file that no
        strategy fits, a connection to sign in to again, or one that would remove transactions) is listed under
        needsAttention and exits with 3, as does any failure; mm never guesses.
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

private fun SuspendingCliktCommand.allowedOption() =
    option(
        "--allow-server",
        metavar = "URL",
        help =
            "Agree that a connection's secrets go to this server, which they weren't given for (repeatable). " +
                "It is remembered in the credentials file",
    ).multiple()

private fun servers(urls: List<String>): Set<String> =
    urls.map { serverOf(it) ?: throw UsageError("'$it' isn't the address of a server, such as https://api.example.com") }.toSet()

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
        runtime.import(folderNames = dirs) { it.add(it.prepareFolders(), replaced) }
    }
}

internal class ImportApisCommand : SuspendingCliktCommand(name = "apis") {
    private val runtime by requireObject<CliRuntime>()
    private val strategies by option("--strategy", metavar = "NAME", help = "Only this strategy's connections (repeatable)")
        .multiple()
    private val full by fullOption()
    private val allowed by allowedOption()

    override fun help(context: Context): String = "Download from every connection and read what came"

    override suspend fun run() {
        val allow = servers(allowed)
        runtime.import(strategyNames = strategies) { it.add(it.prepareDownloads(full, allow)) }
    }
}

internal class ImportEverythingCommand : SuspendingCliktCommand(name = "all") {
    private val runtime by requireObject<CliRuntime>()
    private val replaced by replacedOption()
    private val full by fullOption()
    private val allowed by allowedOption()

    override fun help(context: Context): String = "Both `import dirs` and `import apis`"

    override suspend fun run() {
        val allow = servers(allowed)
        runtime.import { it.add(it.prepareFolders() + it.prepareDownloads(full, allow), replaced) }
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
        runtime.import(folderNames = dirs) {
            it.add(it.prepareReadAgain(onlyThose = dirs.isNotEmpty()), removalsAsked = true)
        }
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

    suspend fun prepareFolders(): Adding {
        val platform = runtime.platform
        val browser = platform.browser(runtime.noBrowser, runtime.console.interactive, runtime.console::error)
        val scanner = FolderScanner(ledger.database, platform.localFolder, platform.driveFolder(session.vault, browser), run.device)
        return run.prepareFolders(scope, scanner, folders)
    }

    /** Downloads, and asks about each connection that would send its secrets to a server that isn't [allowed]. */
    suspend fun prepareDownloads(
        full: Boolean,
        allowed: Set<String>,
    ): Adding {
        val http = runtime.platform.http()
        var adding = run.prepareDownloads(scope, session.vault, http, strategies, full)
        for (agreement in adding.toAgree) {
            if (agreed(agreement, allowed)) adding = run.agree(scope, adding, agreement, session.vault, http)
        }
        return adding
    }

    private suspend fun agreed(
        agreement: ServerAgreement,
        allowed: Set<String>,
    ): Boolean {
        if (allowed.containsAll(agreement.servers)) return true
        val console = runtime.console
        val servers = agreement.servers.sorted()
        if (console.interactive) {
            return console.confirm(
                "${agreement.connection}: send its secrets to ${servers.joinToString(" and ")}, which they weren't given for?",
                default = false,
            )
        }
        console.error("${agreement.connection}: to agree, run it again with ${servers.joinToString(" ") { "--allow-server $it" }}")
        return false
    }

    suspend fun prepareReadAgain(onlyThose: Boolean): Adding = run.prepareReadAgain(scope, folders.takeIf { onlyThose })

    /** Saves what was read as one change, but for what a person has to see first. */
    suspend fun add(
        adding: Adding,
        replaced: ReplacedChoice? = null,
        removalsAsked: Boolean = false,
    ) {
        scope.report("Working out what it changes")
        val previewed = run.previewToSaveAtOnce(adding, replaced?.replaced ?: Replaced.ASK, removalsAsked)
        scope.report("Saving")
        run.confirm(previewed)
    }
}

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
        val run = ImportRun.start(session.ledger, platform.device())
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
