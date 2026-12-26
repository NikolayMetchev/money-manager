package com.moneymanager.pages.setup

import com.moneymanager.core.db.Ledger
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.imports.changeOnCopy
import com.moneymanager.core.model.CatalogueIndex
import com.moneymanager.core.model.CatalogueKind
import com.moneymanager.core.model.Device
import com.moneymanager.core.strategy.Catalogue
import com.moneymanager.core.strategy.CatalogueInstaller
import com.moneymanager.core.strategy.CatalogueItem
import com.moneymanager.core.strategy.CatalogueState
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.pages.parts.matchesQuery
import kotlinx.coroutines.withContext

/** One published strategy, location or list of assets, and where it stands here. */
data class CatalogueLine(
    val item: CatalogueItem,
    val name: String,
    val says: String,
    /** "Add" or "Update", or null when there is nothing to do. */
    val offers: String?,
)

/** What the catalogue lists. [problem] says why it couldn't be read. */
data class CataloguePage(
    val lines: List<CatalogueLine>,
    val problem: String? = null,
) {
    /** What "Add all" takes: everything that isn't here yet. */
    val addable: List<CatalogueLine> get() = lines.filter { it.item.state == CatalogueState.NOT_ADDED }

    fun matching(query: String): List<CatalogueLine> = lines.filter { matchesQuery(query, it.name) }
}

/**
 * The published catalogue (docs/v2/design/ui/setup-imports.md, "The catalogue"), for the wizard and for Set-up. What it
 * last listed is kept while the app is open.
 */
class CataloguePages(
    private val ledger: Ledger,
    private val device: () -> Device,
    private val catalogue: () -> Catalogue,
) {
    private val database = ledger.database
    private var index: CatalogueIndex? = null

    private fun installer() = CatalogueInstaller(database, device())

    suspend fun page(refresh: Boolean = false): CataloguePage =
        withContext(ioDispatcher) {
            val read =
                runCatchingCancellable {
                    index?.takeUnless { refresh } ?: catalogue().index().also { index = it }
                }.getOrElse { return@withContext CataloguePage(emptyList(), it.message ?: "The catalogue could not be read") }
            CataloguePage(installer().states(read).map(::line))
        }

    /**
     * Adds or updates each of [lines], locations and assets before the strategies that may name them. Null when all went
     * well, and otherwise what didn't.
     */
    suspend fun add(lines: List<CatalogueLine>): String? =
        withContext(ioDispatcher) {
            val problems =
                lines.sortedBy { ORDER.indexOf(it.item.entry.kind) }.mapNotNull { line ->
                    runCatchingCancellable { add(line.item) }.exceptionOrNull()?.let { "${line.name}: ${it.message}" }
                }
            problems.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }

    private suspend fun add(item: CatalogueItem) {
        val text = catalogue().artifact(item.entry)
        val installer = installer()
        when (item.entry.kind) {
            CatalogueKind.STRATEGY -> {
                installer.installStrategy(text)
            }

            CatalogueKind.LOCATION -> {
                installer.installLocation(text)
            }

            CatalogueKind.ASSETS -> {
                val change = ledger.changeOnCopy { CatalogueInstaller(it, device()).previewEntities(text) }
                val report = change.confirm()
                require(report.status == RequestStatus.SAVED) { report.problems.firstOrNull() ?: "It couldn't be added" }
            }
        }
    }

    private fun line(item: CatalogueItem): CatalogueLine {
        val says =
            when (item.state) {
                CatalogueState.NOT_ADDED -> ""
                CatalogueState.HAVE -> "Added"
                CatalogueState.NEWER -> "A newer one is published"
                CatalogueState.CHANGED_HERE -> "You changed it"
                CatalogueState.BOTH_CHANGED -> "Both changed"
            }
        val offers =
            when (item.state) {
                CatalogueState.NOT_ADDED -> "Add"
                CatalogueState.NEWER -> "Update"
                else -> null
            }
        return CatalogueLine(item, item.entry.name, says, offers)
    }

    private companion object {
        val ORDER = listOf(CatalogueKind.ASSETS, CatalogueKind.LOCATION, CatalogueKind.STRATEGY)
    }
}
