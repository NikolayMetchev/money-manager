package com.moneymanager.pages.setup

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.SourceQueries
import com.moneymanager.core.strategy.DifferingPart
import com.moneymanager.core.strategy.StoredStrategy
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyException
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.builtInStrategies
import com.moneymanager.core.strategy.differingParts
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.parts.matchesQuery
import kotlinx.coroutines.withContext

/** One strategy of the list. */
data class StrategyRow(
    val name: String,
    /** Whose files or bank it reads, and how: files, a connection. */
    val says: String,
    /** It has read a source, or has a connection. */
    val inUse: Boolean,
    /** Why it can't be read, or null. */
    val problem: String? = null,
    /** A newer one is published. */
    val update: Boolean = false,
) {
    fun matches(query: String): Boolean = matchesQuery(query, name, says)
}

/** A thing that uses a strategy, by the id of its page. */
data class UsedBy(
    val id: Long,
    val name: String,
)

data class StrategyPage(
    val name: String,
    val says: String,
    val problem: String?,
    val files: List<UsedBy>,
    val connections: List<UsedBy>,
    /** It came with the app, and this database has no copy of its own. */
    val builtIn: Boolean,
)

/** What adding a strategy file would do. */
data class StrategyFileAddition(
    val name: String,
    val says: String,
    val parts: List<DifferingPart>,
    val text: String,
    /** Why it can't be added, or null when it can. */
    val problem: String? = null,
)

/** The strategies of Set-up (docs/v2/design/ui/setup-imports.md, "Strategies"). */
class StrategyPages(
    private val database: MoneyManagerDatabase,
    private val catalogue: CataloguePages? = null,
) {
    private val files = StrategyFiles(database)
    private val queries = SetupQueries(database)

    private class Known(
        val name: String,
        val strategy: Strategy?,
        val problem: String?,
        val builtIn: Boolean,
    )

    /** Those stored and those that came with the app, which were not removed. */
    private suspend fun known(): List<Known> {
        val stored =
            files.stored().map {
                when (it) {
                    is StoredStrategy.Readable -> Known(it.name, it.strategy, null, builtIn = false)
                    is StoredStrategy.Unreadable -> Known(it.name, null, it.problems.firstOrNull(), builtIn = false)
                }
            }
        val here = queries.strategies().map { it.name.lowercase() }.toSet()
        val others = builtInStrategies.filter { it.name.lowercase() !in here }.map { Known(it.name, it, null, builtIn = true) }
        return (stored + others).sortedBy { it.name.lowercase() }
    }

    /** How many there are that can be used, with those that came with the app. */
    suspend fun usable(): Int = withContext(ioDispatcher) { known().count { it.problem == null } }

    suspend fun list(): List<StrategyRow> =
        withContext(ioDispatcher) {
            val connected = queries.connections().map { it.strategy.lowercase() }.toSet()
            val read =
                SourceQueries(database)
                    .listing()
                    .sources
                    .mapNotNull { it.strategy?.lowercase() }
                    .toSet()
            val newer = catalogue?.newerStrategies().orEmpty()
            known().map {
                val name = it.name.lowercase()
                StrategyRow(
                    it.name,
                    says(it.strategy),
                    inUse = name in connected || name in read,
                    problem = it.problem,
                    update = name in newer,
                )
            }
        }

    /** Null if there is no such strategy any more. */
    suspend fun page(name: String): StrategyPage? =
        withContext(ioDispatcher) {
            val known = known().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return@withContext null
            val read =
                SourceQueries(database)
                    .listing()
                    .sources
                    .filter { it.strategy.equals(known.name, ignoreCase = true) }
                    .map { UsedBy(it.id, it.name) }
            val connections =
                queries
                    .connections()
                    .filter { it.strategy.equals(known.name, ignoreCase = true) }
                    .map { UsedBy(it.id, it.name) }
            StrategyPage(known.name, says(known.strategy), known.problem, read, connections, known.builtIn)
        }

    /** The file to give to someone, or null if there is none that can be written. */
    suspend fun export(name: String): String? =
        files.export(name)
            ?: builtInStrategies.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let(StrategyJson::write)

    /** What adding [text] would do. */
    suspend fun preview(text: String): StrategyFileAddition =
        withContext(ioDispatcher) {
            val addition =
                try {
                    files.preview(text)
                } catch (refused: StrategyException) {
                    return@withContext StrategyFileAddition("", "", emptyList(), text, refused.problems.joinToString("\n"))
                }
            val name = addition.strategy.name
            val old = addition.replaces ?: builtInStrategies.firstOrNull { it.name.equals(name, ignoreCase = true) }
            val parts = old?.let { differingParts(it, addition.strategy.copy(name = it.name)) }.orEmpty()
            val says =
                when {
                    old == null -> "$name will be added"
                    parts.isEmpty() -> "$name is here already, and the file is the same"
                    else -> "$name will be replaced. It differs in:"
                }
            StrategyFileAddition(name, says, parts, text)
        }

    suspend fun add(text: String) {
        val _ = files.add(text)
    }

    suspend fun remove(name: String) {
        val _ = files.remove(name)
    }

    private fun says(strategy: Strategy?): String {
        if (strategy == null) return "Can't be read"
        val how =
            when {
                strategy.api == null -> "Files"
                strategy.recognise == null -> "Connection"
                else -> "Files and connection"
            }
        return listOfNotNull(strategy.institution, how).joinToString("  ·  ")
    }
}
