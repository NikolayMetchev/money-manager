package com.moneymanager.cli

import com.github.ajalt.clikt.core.UsageError
import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.database.Ledger
import com.moneymanager.di.AppGraph
import com.moneymanager.di.DatabaseGraph
import com.moneymanager.di.createAppGraph
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.files.expandTilde
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.presenter.wizard.AppFolderPlaces
import com.moneymanager.remotestorage.googledrive.GOOGLE_DRIVE_PROVIDER_ID
import com.moneymanager.remotestorage.googledrive.GoogleOAuthDefaults
import com.moneymanager.remotestorage.sync.ChangesNotInCloud
import com.moneymanager.remotestorage.sync.CloseChoice
import com.moneymanager.remotestorage.sync.CloseProblem
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudBinding
import com.moneymanager.remotestorage.sync.CloudCopy
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.NoCloudCopy
import com.moneymanager.remotestorage.sync.close
import com.moneymanager.session.Databases
import com.moneymanager.session.Startup
import com.moneymanager.strategycatalog.Catalogue
import com.moneymanager.terminal.Prompter
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The global options that say what happens to the cloud copy around a command. */
internal data class CloudOptions(
    /** Download the copy before running. */
    val hydrate: Boolean,
    /** Upload changes afterwards; null asks in a terminal and otherwise doesn't. */
    val push: Boolean?,
    /** Keep the database on this device afterwards; null asks in a terminal and otherwise keeps it. */
    val keepLocal: Boolean?,
    val noBrowser: Boolean,
)

/** An open database and what belongs to it, for as long as a command runs. */
internal class CliSession(
    val app: AppGraph,
    private val console: Console,
    /** Who is asked: the console, or the dialogs of the full-screen terminal. */
    private val prompter: Prompter,
    /** The database wasn't here and was fetched from the cloud for this command. */
    val restored: Boolean,
) {
    val databases: Databases get() = app.databases
    val cloud: CloudDatabases get() = app.cloud
    val vault: CredentialVault get() = app.vault

    /** The pages and reads of the open database. */
    fun database(): DatabaseGraph = app.createDatabaseGraph(DatabaseParams(ledger, app.params.scope))

    /** A download replaces it, so it is asked for each time. */
    val ledger: Ledger get() = checkNotNull(databases.current.value)

    /** The copy in the cloud of the open database, which there has to be one of. */
    fun requireBinding(): CloudBinding = cloud.binding(ledger.location) ?: throw UsageError("This database has no copy in the cloud")

    /** Fetches the database that isn't here: the copy whose mark starts with [mark], or the only one. */
    suspend fun restore(
        location: String,
        mark: String?,
    ) {
        unlockCloud(location)
        cloud.restore(location) { copies ->
            when {
                mark != null -> copies.marked(mark)
                copies.isEmpty() -> throw NoCloudCopy()
                else -> copies.singleOrNull() ?: chooseCopy(copies)
            }
        }
    }

    /** Takes the password of the copy in the cloud, from the environment or the person, until one opens it. */
    suspend fun unlockCloud(location: String = ledger.location) {
        if (cloud.isUnlocked(location)) return
        val name = checkNotNull(cloud.binding(location)).name
        val supplied = console.suppliedCloudPassword()
        repeat(Console.MAX_ATTEMPTS) {
            val password =
                supplied
                    ?: prompter.takeIf { asked -> asked.interactive }?.secret("Password of the cloud copy $name")
                    ?: throw NeedsAttention(
                        "The password of the cloud copy $name is needed: set ${Console.CLOUD_PASSWORD_ENV} or run in a terminal",
                    )
            val failure = runCatchingCancellable { cloud.unlock(location, password) }.exceptionOrNull() ?: return
            if (failure !is ArchiveDecryptionException) throw failure
            if (supplied != null) needsAttention("The password of the cloud copy $name is wrong")
            prompter.error("Wrong password.")
        }
        needsAttention("The password of the cloud copy $name is wrong")
    }
}

/**
 * How a command gets its database: the one named by `--db`, or the one opened last. `mm` never creates one, as a
 * mistyped path would then look like an empty database. A database with a copy in the cloud is used as it is here, and
 * is uploaded or deleted afterwards only as the options or the person say.
 */
internal class CliDatabase(
    private val platform: CliPlatform,
    private val named: String?,
    private val options: CloudOptions,
    private val console: Console,
) {
    /** What went wrong with the cloud once the command had done its work: the command's result still counts. */
    var problem: String? = null
        private set

    suspend fun <T> use(
        dropRestoredCopy: Boolean = false,
        block: suspend (DatabaseGraph) -> T,
    ): T = session(dropRestoredCopy) { block(it.database()) }

    /**
     * Opens the database, runs [block] on it and closes it. With [dropRestoredCopy], a copy fetched from the cloud only
     * for this command is deleted again. [replacing] is for `download`, which does the fetching itself, and [copy] is the
     * mark of the copy to fetch when the cloud holds several.
     */
    suspend fun <T> session(
        dropRestoredCopy: Boolean = false,
        replacing: Boolean = false,
        copy: String? = null,
        at: String? = null,
        prompter: Prompter = console,
        printSignIn: (String) -> Unit = console::error,
        block: suspend (CliSession) -> T,
    ): T =
        coroutineScope {
            val browser = platform.browser(options.noBrowser, console.interactive, printSignIn)
            val app =
                createAppGraph(
                    AppParams(
                        platform.settings(),
                        platform.store,
                        platform.vaultStorage,
                        ::vaultPathBesideDatabaseFile,
                        cloudProviders = { platform.cloud(it, browser) },
                        account = CloudAccount(GOOGLE_DRIVE_PROVIDER_ID).takeIf { GoogleOAuthDefaults.isConfigured },
                        deviceName = console.computersName(),
                        scope = this,
                        places = AppFolderPlaces,
                        folderSources = { FolderSources(platform.localFolder, platform.driveFolder(it, browser)) },
                        catalogue = { Catalogue(platform.http()) },
                        http = platform.http,
                        backsUpCredentials = false,
                    ),
                )
            val databases = app.databases
            val cloud = app.cloud
            val vault = app.vault
            val location = if (at == null) locate(databases) else platform.store.canonical(at)
            vault.bindToDatabase(location)
            val unlocker = launch { VaultUnlocker(vault, console, prompter).answerRequests() }
            val restored = cloud.binding(location) != null && !platform.store.exists(location)
            val session = CliSession(app, console, prompter, restored)
            try {
                if (restored) session.restore(location, copy)
                if (at != null && !platform.store.exists(location) && cloud.binding(location) == null) {
                    databases.create(location)
                } else {
                    databases.open(location)
                }
                var succeeded = false
                val drop = restored && dropRestoredCopy
                try {
                    prepare(session, restored, replacing, prompter)
                    if (!replacing) databases.finishRulesCheck(session.ledger)
                    val result = block(session)
                    succeeded = true
                    result
                } finally {
                    withContext(NonCancellable) {
                        if (succeeded) {
                            close(session, drop, ask = true, prompter = prompter)
                        } else {
                            // The command's own failure is what is told, and the database here is kept.
                            val _ = runCatching { close(session, drop, ask = false, prompter = prompter) }
                            databases.close()
                        }
                    }
                }
            } finally {
                unlocker.cancel()
            }
        }

    private suspend fun locate(databases: Databases): String =
        when (val startup = databases.startup(named?.let(::expandTilde))) {
            is Startup.Open -> {
                startup.location
            }

            is Startup.Create -> {
                throw UsageError("No database at ${startup.location}")
            }

            is Startup.Choose -> {
                throw UsageError(
                    startup.gone?.let { "The database opened last, $it, is no longer there: pass --db <path>" }
                        ?: "No database to open: pass --db <path>, or open one in the desktop app first",
                )
            }
        }

    private suspend fun prepare(
        session: CliSession,
        restored: Boolean,
        replacing: Boolean,
        prompter: Prompter,
    ) {
        val binding = session.cloud.binding(session.ledger.location)
        if (binding == null) {
            if (options.hydrate) throw UsageError("--hydrate needs a database with a copy in the cloud")
            return
        }
        if (replacing) return
        if (options.hydrate) {
            session.unlockCloud()
            if (!restored) download(session)
        }
        // Without the password nothing is asked of the cloud: what was seen there last still keeps the database locked.
        if (session.cloud.isUnlocked(session.ledger.location) || console.suppliedCloudPassword() != null) {
            runCatchingCancellable { session.cloud.check(session.ledger) }
                .onFailure { prompter.warn("Couldn't compare ${binding.name} with the cloud: ${it.message}") }
        }
        val download = if (prompter === console) "Run `mm download`." else "Press d on Set-up."
        session.ledger.externalWriteLock?.let { prompter.warn("$it $download") }
    }

    private suspend fun download(session: CliSession) {
        val failure = runCatchingCancellable { session.cloud.download(session.databases) }.exceptionOrNull() ?: return
        if (failure !is ChangesNotInCloud) throw failure
        needsAttention("This device has changes that are not in the cloud. To lose them, run `mm download --discard-changes`.")
    }

    private suspend fun passwordToUpload(
        session: CliSession,
        binding: CloudBinding,
        ask: Boolean,
        prompter: Prompter,
    ): String? {
        if (session.cloud.isUnlocked(binding.location)) return null
        return console.suppliedCloudPassword()
            ?: prompter.takeIf { ask && it.interactive }?.secret("Password of the cloud copy ${binding.name}")
    }

    private suspend fun close(
        session: CliSession,
        dropRestored: Boolean,
        ask: Boolean,
        prompter: Prompter,
    ) {
        val databases = session.databases
        val ledger = databases.current.value ?: return
        val binding = session.cloud.binding(ledger.location)
        val changed = binding != null && ledger.mark() != binding.syncedMark
        val drop = options.keepLocal == false || (options.keepLocal == null && dropRestored)
        if (binding == null || (!changed && !drop)) {
            databases.close()
            return
        }
        val person = prompter.takeIf { ask && it.interactive && changed }
        val upload = changed && (options.push ?: (person?.confirm("Upload the changes to ${binding.name}", default = true) == true))
        val keepLocal =
            options.keepLocal
                ?: if (dropRestored) false else person?.confirm("Keep the database on this device", default = true) != false
        val password = if (upload) passwordToUpload(session, binding, ask, prompter) else null
        val losing = !keepLocal && changed && !upload
        val discard =
            losing && person?.confirm("Delete it here and lose the changes that are not in the cloud", default = false) == true
        val result = session.cloud.close(databases, CloseChoice(upload, keepLocal, password, discardChanges = discard))
        result.problem?.let { problem = "${binding.name}: ${it.explanation} The database is kept here." }
        if (!upload && changed && result.keptLocal) {
            prompter.warn("There are changes here that are not uploaded to ${binding.name}; rerun with --push or `mm upload`.")
        }
    }
}

/** The one copy whose mark starts with [mark]. */
internal fun List<CloudCopy>.marked(mark: String): CloudCopy =
    singleOrNull { it.mark.startsWith(mark) }
        ?: throw UsageError("No one copy has the mark $mark. There are: ${joinToString { it.mark }}")

internal fun chooseCopy(copies: List<CloudCopy>): Nothing =
    needsAttention(
        "Two devices uploaded without seeing each other. Choose with `mm download --copy`: ${copies.joinToString { it.mark }}",
    )

private val CloseProblem.explanation: String
    get() =
        when (this) {
            CloseProblem.PASSWORD_NEEDED -> {
                "Didn't upload: set ${Console.CLOUD_PASSWORD_ENV}."
            }

            CloseProblem.WRONG_PASSWORD -> {
                "Didn't upload: the password is wrong."
            }

            CloseProblem.CLOUD_UNAVAILABLE -> {
                "The cloud couldn't be reached."
            }

            CloseProblem.CHANGED_IN_CLOUD -> {
                "Didn't upload: the cloud has a copy that this device never saw. See `mm download` and `mm upload`."
            }

            CloseProblem.NOT_IN_CLOUD -> {
                "The database was not deleted here: the cloud doesn't have it as it is."
            }
        }
