package com.moneymanager.presenter.setup

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.CatalogueIndex
import com.moneymanager.domain.model.CatalogueKind
import com.moneymanager.domain.model.Device
import com.moneymanager.importdirectory.Change
import com.moneymanager.importdirectory.changeOnCopy
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.Remembered
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.matchesQuery
import com.moneymanager.strategycatalog.Catalogue
import com.moneymanager.strategycatalog.CatalogueInstaller
import com.moneymanager.strategycatalog.CatalogueItem
import com.moneymanager.strategycatalog.CatalogueState
import com.moneymanager.strategycatalog.DifferingPart
import com.moneymanager.strategycatalog.differingParts
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlin.time.Clock
import kotlin.time.Instant

/** One published strategy, location or list of assets, and where it stands here. */
data class CatalogueLine(
    val item: CatalogueItem,
    val name: String,
    val says: String,
    /** "Add", "Update", "Put it back" or "Compare", or null when there is nothing to do. */
    val offers: String?,
)

/** What the catalogue lists. [problem] says why it couldn't be read, and then [lines] are those last seen. */
data class CataloguePage(
    val lines: List<CatalogueLine>,
    val problem: String? = null,
) {
    /** What "Add all" takes: everything that isn't here yet. */
    val addable: List<CatalogueLine> get() = lines.filter { it.item.state == CatalogueState.NOT_ADDED }

    /** What "Update all" takes: what a newer one is published of. What a person changed is left alone. */
    val updatable: List<CatalogueLine> get() = lines.filter { it.item.state == CatalogueState.NEWER }

    fun matching(query: String): List<CatalogueLine> = lines.filter { matchesQuery(query, it.name) }
}

/** The index as it was last read, and when. */
@Serializable
data class CatalogueSeen(
    val index: CatalogueIndex,
    val at: Instant,
)

private val SEEN = Remembered<CatalogueSeen?>("catalogue", CatalogueSeen.serializer().nullable, null)

/**
 * The published catalogue (docs/v2/design/ui/setup-imports.md, "The catalogue"), for the wizard and for Set-up. What it
 * last listed is kept while the app is open, and on the device for when there is no network.
 */
class CataloguePages(
    private val ledger: Ledger,
    private val device: () -> Device,
    private val memory: DeviceMemory? = null,
    private val clock: () -> Instant = { Clock.System.now() },
    private val catalogue: () -> Catalogue,
) {
    private val database = ledger.database
    private var index: CatalogueIndex? = null

    private fun installer() = CatalogueInstaller(database, device())

    suspend fun page(refresh: Boolean = false): CataloguePage =
        withContext(ioDispatcher) {
            val read =
                runCatchingCancellable {
                    index?.takeUnless { refresh }
                        ?: catalogue().index().also {
                            index = it
                            memory?.device?.set(SEEN, CatalogueSeen(it, clock()))
                        }
                }
            val failure = read.exceptionOrNull() ?: return@withContext CataloguePage(lines(read.getOrThrow()))
            val says = failure.message ?: "The catalogue could not be read"
            val seen = memory?.device?.get(SEEN) ?: return@withContext CataloguePage(emptyList(), says)
            val day = dateText(LocalDate.parse(seen.at.toString().substringBefore('T')))
            CataloguePage(lines(seen.index), "$says. This is what was there on $day.")
        }

    /** The strategies of which a newer one was published when it was last read, without reading it now. */
    suspend fun newerStrategies(): Set<String> {
        val seen = index ?: memory?.device?.get(SEEN)?.index ?: return emptySet()
        return installer()
            .states(seen)
            .filter { it.entry.kind == CatalogueKind.STRATEGY && it.state == CatalogueState.NEWER }
            .map { it.entry.name.lowercase() }
            .toSet()
    }

    /** What differs between what is here and what is published, part by part, to show before it is replaced. */
    suspend fun differences(line: CatalogueLine): List<DifferingPart> =
        withContext(ioDispatcher) {
            val published = catalogue().artifact(line.item.entry)
            val here = installer().heldFile(line.item.entry.kind, line.item.entry.name) ?: return@withContext emptyList()
            differingParts(here, published)
        }

    /** What adding or updating a list of assets would do, as a report to confirm. */
    suspend fun review(line: CatalogueLine): Change {
        val text = catalogue().artifact(line.item.entry)
        return ledger.changeOnCopy { CatalogueInstaller(it, device()).previewEntities(text) }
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
        val change =
            when (item.entry.kind) {
                CatalogueKind.STRATEGY -> {
                    val _ = installer().installStrategy(text)
                    return
                }

                CatalogueKind.LOCATION -> {
                    ledger.changeOnCopy { CatalogueInstaller(it, device()).previewLocation(text) }
                }

                CatalogueKind.ASSETS -> {
                    ledger.changeOnCopy { CatalogueInstaller(it, device()).previewEntities(text) }
                }
            }
        val report = change.confirm()
        require(report.status == RequestStatus.SAVED) { report.problems.firstOrNull() ?: "It couldn't be added" }
    }

    private suspend fun lines(read: CatalogueIndex): List<CatalogueLine> = installer().states(read).map(::line)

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
                CatalogueState.CHANGED_HERE -> "Put it back"
                CatalogueState.BOTH_CHANGED -> "Compare"
                CatalogueState.HAVE -> null
            }
        return CatalogueLine(item, item.entry.name, says, offers)
    }

    private companion object {
        val ORDER = listOf(CatalogueKind.ASSETS, CatalogueKind.LOCATION, CatalogueKind.STRATEGY)
    }
}
