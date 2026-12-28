package com.moneymanager.presenter.strategy

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.apiimporter.OpenedDownload
import com.moneymanager.apiimporter.PlatformTransport
import com.moneymanager.apiimporter.ServerTry
import com.moneymanager.apiimporter.connections
import com.moneymanager.apiimporter.keptResponses
import com.moneymanager.apiimporter.tryServer
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.csvimporter.FirstStrategy
import com.moneymanager.csvimporter.OpenedFile
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.allowingColumns
import com.moneymanager.csvimporter.firstStrategy
import com.moneymanager.csvimporter.secretServers
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importdirectory.typedPages
import com.moneymanager.presenter.core.Memory
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SourceQueries
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles

/** How many of the files that were read with a strategy are offered to try it on. */
private const val OFFERED_FILES = 20
private const val DAY_LENGTH = 10

/** A file of the database that a strategy can be tried on. */
data class SampleChoice(
    val source: Long,
    val name: String,
)

/** What an editor starts with. */
data class OpenedStrategy(
    /** Null if the stored one can't be read: [text] then holds it, with [problems]. */
    val strategy: Strategy?,
    val text: String,
    val problems: List<String>,
    /** Whether it came with the app and this database has no copy of its own. */
    val builtIn: Boolean,
    /** The files that were read with it, the newest first. */
    val samples: List<SampleChoice>,
    /** This database holds its own copy of it, which can be renamed. */
    val ownCopy: Boolean = false,
    /** It is a built-in strategy that this database changed, and the built-in one can be taken again. */
    val changedBuiltIn: Boolean = false,
    /** It is proposed for a file, and isn't saved yet. */
    val new: Boolean = false,
    /** What the draft starts as, where that isn't what is saved. */
    val draft: Strategy? = null,
    /** A file that was chosen to try it on, which the database doesn't have. */
    val offered: SourceFile? = null,
    /** What a person is told of how it was made. */
    val notes: List<String> = emptyList(),
)

/** A connection that uses a strategy, which the server can be tried with. */
data class ConnectionChoice(
    val id: Long,
    val name: String,
    /** When it was last downloaded. */
    val says: String,
)

/** The reading and saving side of the strategy editor. */
class EditorPages(
    val ledger: Ledger,
    /** The time and device of a change, for the report of what a draft would add. */
    internal val stamp: () -> ChangeStamp,
    /** For the secrets of a connection. Without it a try is given typed ones alone. */
    internal val vault: CredentialVault? = null,
    /** What this device keeps for this database, such as drafts that weren't saved. */
    drafts: Memory? = null,
    private val transport: () -> HttpTransport = { PlatformTransport() },
) {
    private val database = ledger.database
    internal val drafts = Drafts(drafts)
    internal val files = StrategyFiles(database)
    private val offers = mutableMapOf<String, Offered>()

    /** Starts a strategy called [name] on [file], which the database doesn't have. It is stored when saved. */
    fun offer(
        name: String,
        file: SourceFile,
    ) {
        offers[name.lowercase()] = Offered(file, api = false)
    }

    /** Starts a strategy for an API called [name], with its server and one request. */
    fun offerApi(name: String) {
        offers[name.lowercase()] = Offered(null, api = true)
    }

    /**
     * Null if there is no strategy of this name. [source] is a file to offer first, whatever read it; where there is no
     * strategy of the name, one is proposed to read that file, or the one that was [offered][offer] of the name. With
     * [allowColumns], the draft also allows the file's new columns.
     */
    suspend fun open(
        name: String,
        source: Long? = null,
        allowColumns: Boolean = false,
    ): OpenedStrategy? {
        val stored = files.stored().firstOrNull { it.name.equals(name, ignoreCase = true) }
        val builtIn = builtInStrategies.firstOrNull { it.name.equals(name, ignoreCase = true) }
        val readable = (stored as? StoredStrategy.Readable)?.strategy ?: builtIn.takeIf { stored == null }
        val offered = offers[name.lowercase()]
        if (stored == null && builtIn == null) {
            if (offered != null) return proposeOffered(name, offered)
            return source?.let { propose(name, it) }
        }
        val sampled = offered?.file ?: source?.let { sourceFile(it) }
        val allowed = readable?.takeIf { allowColumns && sampled != null }
        val columns = allowed?.let { newColumns(checkNotNull(sampled), it) }.orEmpty()
        val text =
            readable?.let { StrategyJson.write(it) }
                ?: database.read.strategiesQueries
                    .strategyByName(name)
                    .awaitAsOneOrNull()
                    ?.definition
                    .orEmpty()
        val read = readWith(stored?.name ?: checkNotNull(builtIn).name)
        val offeredFirst = source?.let { id -> choice(id) }
        val samples = (listOfNotNull(offeredFirst) + read).distinct().take(OFFERED_FILES)
        return OpenedStrategy(
            readable,
            text,
            (stored as? StoredStrategy.Unreadable)?.problems.orEmpty(),
            builtIn = stored == null,
            samples,
            ownCopy = stored is StoredStrategy.Readable,
            changedBuiltIn = differsFromBuiltIn(name),
            draft = columns.takeIf { it.isNotEmpty() }?.let { allowed?.allowingColumns(it) },
            offered = offered?.file,
            notes =
                listOfNotNull(
                    columns
                        .takeIf { it.isNotEmpty() }
                        ?.let { "Added to \"May have\": ${it.joinToString()}. Nothing else changed. Save to keep it." },
                ),
        )
    }

    private suspend fun choice(source: Long): SampleChoice? =
        SourceQueries(database).overview(source)?.let { SampleChoice(source, it.source.name) }

    /** Every file and download that was read with the strategy [name], the newest first. */
    suspend fun readWith(name: String): List<SampleChoice> =
        database.read.strategiesQueries
            .sourcesReadWithStrategy(name)
            .awaitAsList()
            .asReversed()
            .mapNotNull { choice(it) }

    /** What the sources in [samples] are known by, to read them again. */
    suspend fun keys(samples: List<SampleChoice>): Set<SourceKey> =
        samples.mapNotNull { SourceQueries(database).overview(it.source)?.source?.key }.toSet()

    /** Goes back to the strategy [name] as it came with the app. */
    suspend fun backToBuiltIn(name: String) {
        files.backToBuiltIn(name)
    }

    private suspend fun sourceFile(source: Long): SourceFile? {
        val file = SourceQueries(database).overview(source)?.source?.name ?: return null
        val bytes =
            database.read.filesQueries
                .originalFile(source)
                .awaitAsOneOrNull() ?: return null
        return SourceFile(file, bytes)
    }

    private suspend fun propose(
        name: String,
        source: Long,
    ): OpenedStrategy? {
        val file = sourceFile(source) ?: return null
        val first = first(name, file) ?: return null
        return proposed(first.strategy, notes(first), listOf(SampleChoice(source, file.name)), offered = null)
    }

    private suspend fun proposeOffered(
        name: String,
        offered: Offered,
    ): OpenedStrategy? {
        if (offered.api) {
            return proposed(
                newApiStrategy(name),
                listOf("Say the server's address, and what to ask it for."),
                emptyList(),
                offered = null,
            )
        }
        val file = offered.file ?: return null
        val first = first(name, file) ?: return null
        return proposed(first.strategy, notes(first), emptyList(), file)
    }

    private suspend fun first(
        name: String,
        file: SourceFile,
    ): FirstStrategy? {
        val currency = SetupQueries(database).defaults().currency
        return try {
            OpenedFile(file).firstStrategy(name, others(name), currency)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        }
    }

    private fun proposed(
        strategy: Strategy,
        notes: List<String>,
        samples: List<SampleChoice>,
        offered: SourceFile?,
    ) = OpenedStrategy(
        strategy,
        StrategyJson.write(strategy),
        emptyList(),
        builtIn = false,
        samples = samples,
        new = true,
        offered = offered,
        notes = notes,
    )

    /**
     * The strategies that read [file] if its new columns are allowed, and the name a new strategy for it would have. For a
     * file that the database doesn't have.
     */
    suspend fun nearlyRead(file: SourceFile): List<String> =
        others("")
            .filter { newColumns(file, it).isNotEmpty() }
            .map { it.name }

    /** The responses of [sample], if it is a download. */
    suspend fun download(sample: SampleChoice): OpenedDownload? {
        val connection =
            database.read.downloadsQueries
                .downloadOfSource(sample.source)
                .awaitAsOneOrNull()
                ?.connection_id ?: return null
        val before =
            database.read.strategiesQueries
                .downloadsForConnection(connection)
                .awaitAsList()
                .filter { it < sample.source }
                .flatMap { database.keptResponses(it) }
        return OpenedDownload(database.keptResponses(sample.source), before)
    }

    /** The connections that use the strategy [name]. */
    suspend fun connections(name: String): List<ConnectionChoice> =
        SetupQueries(database)
            .connections()
            .filter { it.strategy.equals(name, ignoreCase = true) }
            .map { entry ->
                ConnectionChoice(
                    entry.id,
                    entry.name,
                    entry.lastDownload?.let { "Downloaded ${it.take(DAY_LENGTH)}" } ?: "Not downloaded yet",
                )
            }

    /** Where the secrets of [connection] would be sent by [draft] that they weren't given for. Asks to unlock. */
    suspend fun serversToAgree(
        connection: Long,
        draft: Strategy,
    ): Set<String> = logins().serversToAgree(connection(connection), draft)

    /**
     * One page of each request of [draft]: with the secrets of [connection], having agreed to [agreed], or with [typed] ones,
     * which are only kept in memory. Nothing is stored.
     */
    suspend fun tryServer(
        draft: Strategy,
        connection: Long?,
        typed: Map<String, String>,
        agreed: Set<String>,
    ): ServerTry {
        if (connection == null) return tryServer(draft, typed, draft.secretServers(), transport())
        val logins = logins()
        val chosen = connection(connection)
        if (agreed.isNotEmpty()) logins.allowServers(chosen, agreed)
        return logins.tryServer(chosen, draft, transport())
    }

    private fun logins() = Connections(database, checkNotNull(vault) { "There is no credentials file here" })

    private suspend fun connection(id: Long) =
        requireNotNull(database.connections().firstOrNull { it.id == id }) { "The connection is gone" }

    /** The file of [sample] as it was added, with the account that was chosen for it, or that all its own lines are on. */
    suspend fun file(sample: SampleChoice): OpenedFile? {
        val bytes =
            database.read.filesQueries
                .originalFile(sample.source)
                .awaitAsOneOrNull() ?: return null
        val account =
            database.read.strategiesQueries
                .chosenAccount(sample.source)
                .awaitAsOneOrNull()
                ?: database.read.strategiesQueries
                    .ownLineAccounts(sample.source)
                    .awaitAsList()
                    .singleOrNull()
        val record =
            account?.let {
                AccountRecord(
                    listOf(
                        Fact(
                            database.read.entitiesQueries
                                .entityName(it)
                                .awaitAsOneOrNull()
                                .orEmpty(),
                        ),
                    ),
                    emptyList(),
                )
            }
        return OpenedFile(SourceFile(sample.name, bytes, record, database.typedPages(sample.source)))
    }

    /** Every strategy for files that this database offers, to say which others fit a sample. */
    suspend fun others(name: String): List<Strategy> {
        val stored = files.stored()
        val own = stored.filterIsInstance<StoredStrategy.Readable>().map { it.strategy }
        val names =
            database.read.queriesQueries
                .strategyList()
                .awaitAsList()
                .map { it.name.lowercase() }
                .toSet()
        return (own + builtInStrategies.filter { it.name.lowercase() !in names })
            .filter { it.recognise != null && !it.name.equals(name, ignoreCase = true) }
    }

    /** Whether a strategy of this name is offered or comes with the app. */
    suspend fun isTaken(name: String): Boolean =
        (files.stored().map { it.name } + builtInStrategies.map { it.name }).any { it.equals(name.trim(), ignoreCase = true) }

    /** Saves [strategy] in place of the one of its name. Throws if it can't be read back. */
    suspend fun save(strategy: Strategy) {
        files.add(StrategyJson.write(strategy))
    }
}

/** A strategy that is being made and that nothing has stored: what it is tried on, if anything. */
internal class Offered(
    val file: SourceFile?,
    val api: Boolean,
)
