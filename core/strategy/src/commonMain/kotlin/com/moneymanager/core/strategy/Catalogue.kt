package com.moneymanager.core.strategy

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.saveHolidayCalendar
import com.moneymanager.core.db.saveImportStrategy
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportPreview
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.SheetContent
import com.moneymanager.core.engine.SourceChange
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.model.AssetCatalogue
import com.moneymanager.core.model.CatalogueEntry
import com.moneymanager.core.model.CatalogueIndex
import com.moneymanager.core.model.CatalogueKind
import com.moneymanager.core.model.CatalogueLocation
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.catalogueJson
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.time.Clock
import kotlin.time.Instant

/** Fetches the portable v2 library. Artifact checksums identify changes without installing them. */
class Catalogue(
    private val http: HttpTransport = PlatformTransport(),
    private val url: String = "https://nikolaymetchev.github.io/money-manager/v2-catalogue",
) {
    suspend fun index(): CatalogueIndex = catalogueJson.decodeFromString(fetch("index.json"))

    suspend fun artifact(entry: CatalogueEntry): String {
        require(entry.file.isNotBlank() && '/' !in entry.file && '\\' !in entry.file && entry.file !in setOf(".", ".."))
        val text = fetch(entry.file)
        require(fileChecksum(text.encodeToByteArray()) == entry.checksum) { "The catalogue entry changed; fetch the index again" }
        when (entry.kind) {
            CatalogueKind.STRATEGY -> require(StrategyJson.read(text).name == entry.name)
            CatalogueKind.ASSETS -> require(catalogueJson.decodeFromString<AssetCatalogue>(text).name == entry.name)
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

/** Installs selected entries through the same strategy storage, import preview and location settings as local files. */
class CatalogueInstaller(
    private val database: MoneyManagerDatabase,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    suspend fun installStrategy(json: String): Long {
        val strategy = StrategyJson.read(json)
        val definition = Json.parseToJsonElement(StrategyJson.write(strategy)).jsonObject
        return database.saveImportStrategy(strategy.name, JsonObject(definition - "name").toString())
    }

    suspend fun installLocation(json: String): Long {
        val location = catalogueJson.decodeFromString<CatalogueLocation>(json)
        return database.saveHolidayCalendar(location.name, TimeZone.of(location.timeZone), location.holidays.map(LocalDate::parse).toSet())
    }

    suspend fun previewAssets(json: String): ImportPreview {
        val catalogue = catalogueJson.decodeFromString<AssetCatalogue>(json)
        require(catalogue.name.isNotBlank())
        val bytes = json.encodeToByteArray()
        val key = SourceKey(fileChecksum(bytes))
        val time = clock()
        val known = database.filesQueries.fileByChecksum(key.value).awaitAsOneOrNull()
        val old =
            database.assetsQueries
                .activeCatalogueDocuments()
                .awaitAsList()
                .filter { it.name == catalogue.name && it.source_id != known }
                .associate { SourceKey(database.filesQueries.sourceChecksum(it.source_id).awaitAsOne()) to SourceChange.REMOVE }
        val removed = known != null && database.sourceLifecycleQueries.isSourceRemoved(known).awaitAsOne()
        val files =
            if (known == null) {
                listOf(
                    FileBatch(
                        "${catalogue.name}.json",
                        emptyMap(),
                        ImportBatch(key, producedAt = time, reading = Reading("Asset catalogue"), records = emptyList(), catalogue = true),
                        bytes,
                        sheets = mapOf(0 to SheetContent(catalogue.name, listOf("Asset"))),
                        catalogueName = catalogue.name,
                    ),
                )
            } else {
                emptyList()
            }
        val changes = if (removed) old + (key to SourceChange.RESTORE) else old
        return database.previewRequest(ImportRequest(files, time, sourceChanges = changes))
    }
}
