package com.moneymanager.strategycatalog

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.apiimporter.PlatformTransport
import com.moneymanager.apiimporter.percentEncode
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.fileChecksum
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.CatalogueEntry
import com.moneymanager.domain.model.CatalogueIndex
import com.moneymanager.domain.model.CatalogueKind
import com.moneymanager.domain.model.CatalogueLocation
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SheetContent
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importer.ImportPreview
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.previewRequest
import com.moneymanager.importer.requireSaved
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.time.Clock
import kotlin.time.Instant

private const val UNREADABLE = "unreadable"

// A field added to the index by a later version is no reason to leave an entry out.
private val indexJson = Json(catalogueJson) { ignoreUnknownKeys = true }

/** The index with its entries not yet read, so that each is read on its own. */
@Serializable
private data class PublishedIndex(
    val entries: List<JsonObject>,
)

/** Fetches the portable v2 library. Artifact checksums identify changes without installing them. */
class Catalogue(
    private val http: HttpTransport = PlatformTransport(),
    private val url: String = "https://nikolaymetchev.github.io/money-manager/strategy-library",
) {
    /**
     * What is published, leaving out each entry this version can't read, such as one of a kind added since, so that it
     * doesn't stop the others from being listed.
     */
    suspend fun index(): CatalogueIndex {
        val published = indexJson.decodeFromString<PublishedIndex>(fetch("index.json")).entries
        val entries = published.mapNotNull(::entry)
        require(entries.isNotEmpty() || published.isEmpty()) { "The published catalogue has nothing this version can read" }
        return CatalogueIndex(entries)
    }

    private fun entry(published: JsonObject): CatalogueEntry? =
        try {
            indexJson.decodeFromJsonElement<CatalogueEntry>(published)
        } catch (_: SerializationException) {
            null
        }

    suspend fun artifact(entry: CatalogueEntry): String {
        require(entry.file.isNotBlank() && '/' !in entry.file && '\\' !in entry.file && entry.file !in setOf(".", ".."))
        val text = fetch(entry.file)
        require(fileChecksum(text.encodeToByteArray()) == entry.checksum) { "The catalogue entry changed; fetch the index again" }
        when (entry.kind) {
            CatalogueKind.STRATEGY -> require(StrategyJson.read(text).name == entry.name)
            CatalogueKind.ASSETS -> require(catalogueJson.decodeFromString<EntityCatalogue>(text).name == entry.name)
            CatalogueKind.LOCATION -> require(catalogueJson.decodeFromString<CatalogueLocation>(text).name == entry.name)
        }
        return text
    }

    private suspend fun fetch(file: String): String {
        val reply = http.send(HttpCall("GET", "${url.trimEnd('/')}/${percentEncode(file)}"))
        require(reply.status in 200..299) { "The catalogue could not be read (HTTP ${reply.status})" }
        return reply.body
    }
}

/** Where a published entry stands against what this database has of it. */
enum class CatalogueState {
    NOT_ADDED,

    /** What is here is what is published. */
    HAVE,

    /** What is here is as it was added, and another is published now. */
    NEWER,

    /** It was changed here, and what is published is what was added. */
    CHANGED_HERE,

    /** Neither is as it was added, or nothing says how it was. */
    BOTH_CHANGED,
}

data class CatalogueItem(
    val entry: CatalogueEntry,
    val state: CatalogueState,
)

/** Installs selected entries through the same strategy storage, import preview and location settings as local files. */
class CatalogueInstaller(
    private val database: LedgerDatabase,
    private val device: Device,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    suspend fun installStrategy(json: String): Long =
        database.transactionWithResult {
            val strategy = StrategyJson.read(json)
            val id = StrategyFiles(database).add(json)
            remember(CatalogueKind.STRATEGY, strategy.name, StrategyJson.write(strategy))
            id
        }

    suspend fun installLocation(json: String): Long {
        val location = catalogueJson.decodeFromString<CatalogueLocation>(json)
        database.applyRequest(locationRequest(location)).requireSaved()
        rememberLocation(location)
        return database.read.settingsQueries
            .calendarByName(location.name)
            .awaitAsOne()
            .id
    }

    /**
     * Works out what adding or replacing a location does, as everything is matched again with it. What is remembered of
     * it is written beside, so that confirming on a copy saves both.
     */
    suspend fun previewLocation(json: String): ImportPreview {
        val location = catalogueJson.decodeFromString<CatalogueLocation>(json)
        val preview = database.previewRequest(locationRequest(location))
        if (preview.report.status == RequestStatus.READY) rememberLocation(location)
        return preview
    }

    private fun locationRequest(location: CatalogueLocation): ImportRequest =
        ImportRequest(
            time = ChangeStamp(clock(), device),
            edits =
                listOf(
                    Edit.SaveLocation(
                        location.name,
                        TimeZoneContext.System.get(location.timeZone),
                        location.holidays.map(LocalDate::parse).toSet(),
                        location.weekendDays.map(DayOfWeek::valueOf).toSet(),
                    ),
                ),
        )

    // As [heldFile] writes it, so that it is known to be unchanged.
    private suspend fun rememberLocation(location: CatalogueLocation) {
        remember(
            CatalogueKind.LOCATION,
            location.name,
            catalogueJson.encodeToString(
                location.copy(
                    holidays = location.holidays.distinct().sorted(),
                    weekendDays =
                        location.weekendDays
                            .map(DayOfWeek::valueOf)
                            .distinct()
                            .sortedBy { it.ordinal }
                            .map { it.name },
                ),
            ),
        )
    }

    /**
     * The strategy or location of this name as it is here, written as a published one is. Null if there is none, or it
     * can't be read, and for a list of assets the source that was added of it.
     */
    suspend fun heldFile(
        kind: CatalogueKind,
        name: String,
    ): String? =
        when (kind) {
            CatalogueKind.STRATEGY -> {
                (StrategyFiles(database).stored().firstOrNull { it.name.equals(name, ignoreCase = true) } as? StoredStrategy.Readable)
                    ?.file
            }

            CatalogueKind.LOCATION -> {
                locationFile(name)
            }

            CatalogueKind.ASSETS -> {
                database.read.cataloguesQueries
                    .activeCatalogueDocuments()
                    .awaitAsList()
                    .lastOrNull { it.name == name }
                    ?.let {
                        database.read.filesQueries
                            .originalFile(it.source_id)
                            .awaitAsOneOrNull()
                    }?.decodeToString()
            }
        }

    /**
     * Where each entry of [index] stands. A strategy or a location is known by its name, and the list of assets by the source
     * that was added of it.
     */
    suspend fun states(index: CatalogueIndex): List<CatalogueItem> =
        database.transactionWithResult {
            val added =
                database.read.cataloguesQueries
                    .addedFromCatalogue()
                    .awaitAsList()
                    .associate { (it.kind to it.name.lowercase()) to it.checksum }
            val strategies = StrategyFiles(database).stored().associateBy { it.name.lowercase() }
            val assets =
                database.read.cataloguesQueries
                    .activeCatalogueDocuments()
                    .awaitAsList()
                    .associate {
                        it.name to
                            database.read.filesQueries
                                .sourceChecksum(it.source_id)
                                .awaitAsOne()
                    }
            index.entries.map { entry ->
                val baseline = added[entry.kind.name to entry.name.lowercase()]
                val here =
                    when (entry.kind) {
                        CatalogueKind.STRATEGY -> {
                            when (val stored = strategies[entry.name.lowercase()]) {
                                null -> null
                                is StoredStrategy.Readable -> fileChecksum(stored.file.encodeToByteArray())
                                is StoredStrategy.Unreadable -> UNREADABLE
                            }
                        }

                        CatalogueKind.LOCATION -> {
                            locationFile(entry.name)?.let { fileChecksum(it.encodeToByteArray()) }
                        }

                        // A source is never changed here, so it is the one that was added.
                        CatalogueKind.ASSETS -> {
                            assets[entry.name]
                        }
                    }
                CatalogueItem(entry, standing(entry, here, if (entry.kind == CatalogueKind.ASSETS) here else baseline))
            }
        }

    private fun standing(
        entry: CatalogueEntry,
        here: String?,
        added: String?,
    ): CatalogueState =
        when {
            here == null -> CatalogueState.NOT_ADDED
            here == entry.checksum -> CatalogueState.HAVE
            added == entry.checksum -> CatalogueState.CHANGED_HERE
            here == added -> CatalogueState.NEWER
            else -> CatalogueState.BOTH_CHANGED
        }

    /** The stored location of this name, written as a published one is. */
    private suspend fun locationFile(name: String): String? {
        val calendar =
            database.read.settingsQueries
                .calendarByName(name)
                .awaitAsOneOrNull() ?: return null
        return catalogueJson.encodeToString(
            CatalogueLocation(
                calendar.name,
                calendar.time_zone,
                database.read.settingsQueries
                    .calendarHolidays(calendar.id)
                    .awaitAsList(),
                database.read.settingsQueries
                    .calendarWeekend(calendar.id)
                    .awaitAsList()
                    .map { DayOfWeek(it.toInt()).name },
            ),
        )
    }

    private suspend fun remember(
        kind: CatalogueKind,
        name: String,
        file: String,
    ) {
        database.write.cataloguesQueries.saveAddedFromCatalogue(kind.name, name, fileChecksum(file.encodeToByteArray()))
    }

    /** A catalogue of assets, or a names file from another database: the same list of entities, kept whole. */
    suspend fun previewEntities(json: String): ImportPreview {
        val catalogue = catalogueJson.decodeFromString<EntityCatalogue>(json)
        require(catalogue.name.isNotBlank())
        val bytes = json.encodeToByteArray()
        val key = SourceKey(fileChecksum(bytes))
        val time = clock()
        val known =
            database.read.filesQueries
                .fileByChecksum(key.value)
                .awaitAsOneOrNull()
        val old =
            database.read.cataloguesQueries
                .activeCatalogueDocuments()
                .awaitAsList()
                .filter { it.name == catalogue.name && it.source_id != known }
                .associate {
                    SourceKey(
                        database.read.filesQueries
                            .sourceChecksum(it.source_id)
                            .awaitAsOne(),
                    ) to SourceChange.REMOVE
                }
        val removed =
            known != null &&
                database.read.sourceLifecycleQueries
                    .isSourceRemoved(known)
                    .awaitAsOne()
        val files =
            if (known == null) {
                listOf(
                    FileBatch(
                        "${catalogue.name}.json",
                        emptyMap(),
                        ImportBatch(key, producedAt = time, reading = Reading("Entity catalogue"), records = emptyList(), catalogue = true),
                        bytes,
                        sheets = mapOf(0 to SheetContent(catalogue.name, listOf("Entity"))),
                        catalogueName = catalogue.name,
                    ),
                )
            } else {
                emptyList()
            }
        val changes = if (removed) old + (key to SourceChange.RESTORE) else old
        return database.previewRequest(ImportRequest(files, ChangeStamp(time, device), sourceChanges = changes))
    }
}
