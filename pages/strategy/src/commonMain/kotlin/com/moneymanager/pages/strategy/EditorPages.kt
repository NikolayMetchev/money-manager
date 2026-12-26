package com.moneymanager.pages.strategy

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.imports.typedPages
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.SourceQueries
import com.moneymanager.core.strategy.OpenedFile
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.StoredStrategy
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.builtInStrategies
import com.moneymanager.core.strategy.firstStrategy

/** How many of the files that were read with a strategy are offered to try it on. */
private const val OFFERED_FILES = 20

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
    /** It is proposed for a file, and isn't saved yet. */
    val new: Boolean = false,
)

/** The reading and saving side of the strategy editor. */
class EditorPages(
    private val database: MoneyManagerDatabase,
) {
    private val files = StrategyFiles(database)

    /**
     * Null if there is no strategy of this name. [source] is a file to offer first, whatever read it; where there is no
     * strategy of the name, one is proposed to read that file.
     */
    suspend fun open(
        name: String,
        source: Long? = null,
    ): OpenedStrategy? {
        val stored = files.stored().firstOrNull { it.name.equals(name, ignoreCase = true) }
        val builtIn = builtInStrategies.firstOrNull { it.name.equals(name, ignoreCase = true) }
        val readable = (stored as? StoredStrategy.Readable)?.strategy ?: builtIn.takeIf { stored == null }
        if (stored == null && builtIn == null) return source?.let { propose(name, it) }
        val text =
            readable?.let { StrategyJson.write(it) }
                ?: database.strategiesQueries
                    .strategyByName(name)
                    .awaitAsOneOrNull()
                    ?.definition
                    .orEmpty()
        val read =
            database.strategiesQueries
                .sourcesReadWithStrategy(stored?.name ?: checkNotNull(builtIn).name)
                .awaitAsList()
                .asReversed()
        val queries = SourceQueries(database)
        val samples =
            (listOfNotNull(source) + read)
                .distinct()
                .take(OFFERED_FILES)
                .mapNotNull { id -> queries.overview(id)?.let { SampleChoice(id, it.source.name) } }
        return OpenedStrategy(
            readable,
            text,
            (stored as? StoredStrategy.Unreadable)?.problems.orEmpty(),
            builtIn = stored == null,
            samples,
        )
    }

    private suspend fun propose(
        name: String,
        source: Long,
    ): OpenedStrategy? {
        val file = SourceQueries(database).overview(source)?.source?.name ?: return null
        val bytes = database.filesQueries.originalFile(source).awaitAsOneOrNull() ?: return null
        val currency = SetupQueries(database).defaults().currency
        val strategy =
            try {
                OpenedFile(SourceFile(file, bytes)).firstStrategy(name, others(name), currency)
            } catch (_: IllegalArgumentException) {
                return null
            } catch (_: UnsupportedOperationException) {
                return null
            }
        return OpenedStrategy(
            strategy,
            StrategyJson.write(strategy),
            emptyList(),
            builtIn = false,
            samples = listOf(SampleChoice(source, file)),
            new = true,
        )
    }

    /** The file of [sample] as it was added, with the account that was chosen for it, or that all its own lines are on. */
    suspend fun file(sample: SampleChoice): OpenedFile? {
        val bytes = database.filesQueries.originalFile(sample.source).awaitAsOneOrNull() ?: return null
        val account =
            database.strategiesQueries.chosenAccount(sample.source).awaitAsOneOrNull()
                ?: database.strategiesQueries
                    .ownLineAccounts(sample.source)
                    .awaitAsList()
                    .singleOrNull()
        val record =
            account?.let {
                AccountRecord(
                    listOf(
                        Fact(
                            database.entitiesQueries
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
            database.queriesQueries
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
