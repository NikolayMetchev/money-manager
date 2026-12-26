package com.moneymanager.test.comparison

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.registerConnection
import com.moneymanager.core.db.saveImportStrategy
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.withFileLedger
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.engine.DownloadBatch
import com.moneymanager.core.engine.EntityKind
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.engine.addEntityFacts
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.createEntity
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.engine.setEntityPattern
import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetKind
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Device
import com.moneymanager.core.model.EntityCatalogue
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.catalogueJson
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.strategy.CatalogueInstaller
import com.moneymanager.core.strategy.Connection
import com.moneymanager.core.strategy.FileKind
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.Value
import com.moneymanager.core.strategy.builtInStrategies
import com.moneymanager.core.strategy.itemsByRequest
import com.moneymanager.core.strategy.read
import com.moneymanager.core.strategy.readDownload
import com.moneymanager.core.strategy.readFile
import com.moneymanager.core.strategy.replay
import kotlinx.io.files.Path
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val FILE_TIME = Instant.parse("2026-12-01T00:00:00Z")
private val COMPARED_ON = Device("00000000-0000-0000-0000-000000000001", "Comparison")
private val CHANGED = ChangeStamp(FILE_TIME, COMPARED_ON)

internal suspend fun Gift.readFiles(
    unread: MutableList<String>? = null,
    progress: (String) -> Unit = {},
): List<FileBatch>? =
    sources
        .filterIsInstance<Given.File>()
        .let { files -> files.mapIndexed { index, file -> file to (file.producedAt ?: (FILE_TIME - (files.size - index).seconds)) } }
        // Each file is produced a moment after the one before, as files a person downloads one by one are: two produced at the
        // same moment that disagree are set aside.
        .mapIndexedNotNull { index, [source, producedAt] ->
            progress("Reading file ${index + 1} of ${sources.count { it is Given.File }}")
            val reading = source.read(producedAt)
            val failure = source.unreadReason(reading)
            if (failure != null) {
                if (unread == null) return null
                unread += failure
                null
            } else {
                (reading as FileReading.Read).file
            }
        }.distinctBy { it.batch.source }

val newApp =
    NewApp { gift ->
        val files = gift.readFiles() ?: return@NewApp null
        replayFiles(gift, files)
    }

internal data class PartialReplay(
    val balances: Balances?,
    val unread: List<String>,
    /** How many records wait for a person, and so aren't in the balances, by the strategy that read them and the reason. */
    val setAside: List<String> = emptyList(),
)

/** A diagnostic replay that omits whole unread files and identifies each omission. */
internal suspend fun replayReadable(
    gift: Gift,
    progress: (String) -> Unit = {},
    output: Path? = null,
    requireComplete: Boolean = false,
): PartialReplay {
    val unread = mutableListOf<String>()
    val files = checkNotNull(gift.readFiles(unread, progress))
    if (requireComplete && unread.isNotEmpty()) return PartialReplay(null, unread)
    val setAside = mutableListOf<String>()
    val balances = replayFiles(gift, files, progress, output, setAside)
    return PartialReplay(balances, unread + if (balances == null) gift.unreadDownloads() else emptyList(), setAside)
}

private suspend fun replayFiles(
    gift: Gift,
    files: List<FileBatch>,
    progress: (String) -> Unit = {},
    output: Path? = null,
    setAside: MutableList<String> = mutableListOf(),
): Balances? {
    val replay: suspend (MoneyManagerDatabase) -> Balances? = replay@{ database ->
        if (gift.assets.isNotEmpty()) {
            CatalogueInstaller(database, COMPARED_ON) { FILE_TIME }.previewEntities(gift.assetCatalogue()).confirm().requireSaved()
        }
        for (name in gift.cards.keys + gift.accountPatterns.keys) {
            val account = database.createEntity(EntityKind.ACCOUNT, name, CHANGED)
            gift.cards[name]?.let { digits ->
                database.addEntityFacts(account, listOf(TypedFact.AccountId(AccountIdentifier.CardLastFour(digits))), CHANGED)
            }
            for (pattern in gift.accountPatterns[name].orEmpty()) {
                database.setEntityPattern(account, pattern, CHANGED)
            }
        }
        val downloads = mutableListOf<DownloadBatch>()
        val connections = mutableMapOf<String, Connection>()
        val earlier = mutableMapOf<String, Map<String, List<JsonElement>>>()
        for ([index, source] in gift.sources.filterIsInstance<Given.Download>().withIndex()) {
            progress("Reading download ${index + 1} of ${gift.sources.count { it is Given.Download }}")
            val producedAt = source.producedAt ?: (FILE_TIME + index.seconds)
            val strategy = builtInStrategies.singleOrNull { it.name == source.name && it.api != null } ?: return@replay null
            val connection =
                connections.getOrPut(source.name) {
                    val strategyId = database.saveImportStrategy(strategy.name, StrategyJson.write(strategy))
                    Connection(database.registerConnection(strategy.name, strategyId), strategy.name, strategy)
                }
            val previous = earlier[source.name].orEmpty()
            val download = strategy.replay(source.recordedAnswers(strategy), producedAt, previous)
            if (download.errors.isNotEmpty()) return@replay null
            val batch = connection.read(download, producedAt, previous)
            if (batch.batch.unread.isNotEmpty()) return@replay null
            downloads += batch
            val current = strategy.itemsByRequest(download.exchanges)
            earlier[source.name] =
                (previous.keys + current.keys).associateWith { name ->
                    (previous[name].orEmpty() + current[name].orEmpty()).distinct()
                }
        }
        progress("Saving ${files.size} readable files and ${downloads.size} downloads in one database")
        database.applyRequest(ImportRequest(files, CHANGED, downloads = downloads)).requireSaved()
        setAside +=
            database.ledgerQueries
                .setAsideByStrategy()
                .awaitAsList()
                .map { "${it.records} of ${it.strategy}: ${it.reason}" }
        progress("Comparing balances")
        // Read as the Accounts page reads them.
        Balances(
            AccountQueries(database).snapshot().accounts.flatMap { entry ->
                entry.balances.map { Holding(entry.account.name, it.asset.symbol) to it.value }
            },
        )
    }
    return if (output == null) withInMemoryLedger(replay) else withFileLedger(output, replay)
}

/** The person's list of assets as v2's own catalogue gives one: a coin's code is a ticker, and so is any other code it has. */
private fun Gift.assetCatalogue(): String =
    catalogueJson.encodeToString(
        EntityCatalogue(
            "Assets",
            assets.map { asset ->
                val codes = (listOf(asset.code) + asset.aliases.filter { it.matches(ASSET_CODE) }).map { Fact(AssetIdentifier.Ticker(it)) }
                AssetRecord(
                    names = (listOf(asset.name) + asset.aliases).map { Fact(it) },
                    identifiers = if (asset.isCurrency) listOf(Fact(AssetIdentifier.CurrencyCode(asset.code))) + codes.drop(1) else codes,
                    kind = Fact(if (asset.isCurrency) AssetKind.CURRENCY else AssetKind.CRYPTO),
                )
            },
        ),
    )

private val ASSET_CODE = Regex("[A-Z0-9.]+")

private suspend fun Given.File.read(producedAt: Instant): FileReading {
    val account = account?.let { AccountRecord(listOf(Fact(it)), emptyList()) }
    val file = SourceFile(name, content, account, typed)
    val reading = readFile(file, producedAt)
    if (reading != FileReading.NotRecognised || chosenStrategy == null) return reading
    val chosen = builtInStrategies.singleOrNull { it.name == chosenStrategy } ?: return reading
    val recognise = chosen.recognise?.takeIf { it.kind == FileKind.QIF } ?: return reading
    // The person's earlier choice identifies the bank. SQLite/PDF evidence still needs its own recognition.
    return readFile(file, producedAt, listOf(chosen.copy(recognise = recognise.copy(conditions = emptyList()))))
}

/** Why v2 doesn't read each file of the gift that it doesn't read yet, one line each. */
internal suspend fun Gift.unreadFiles(): List<String> =
    sources.filterIsInstance<Given.File>().mapNotNull { source ->
        source.unreadReason(source.read(source.producedAt ?: FILE_TIME))
    }

private fun Given.File.unreadReason(reading: FileReading): String? =
    when (reading) {
        is FileReading.Read -> {
            reading.file.batch.unread
                .takeIf { it.isNotEmpty() }
                ?.let { "$name: ${it.size} rows unread, the first ${it.first()}" }
        }

        else -> {
            "$name: $reading"
        }
    }

/** Lists unread recordings on the local comparison report, without contacting a provider. */
internal fun Gift.unreadDownloads(): List<String> {
    val earlier = mutableMapOf<String, Map<String, List<JsonElement>>>()
    return sources.filterIsInstance<Given.Download>().flatMap { source ->
        val strategy =
            builtInStrategies.singleOrNull { it.name == source.name && it.api != null }
                ?: return@flatMap listOf("${source.name}: no API strategy")
        val previous = earlier[source.name].orEmpty()
        val download = strategy.replay(source.recordedAnswers(strategy), source.producedAt ?: FILE_TIME, previous)
        val output = strategy.readDownload(download.exchanges, previous)
        val current = strategy.itemsByRequest(download.exchanges)
        earlier[source.name] =
            (previous.keys + current.keys).associateWith { name ->
                (previous[name].orEmpty() + current[name].orEmpty()).distinct()
            }
        download.errors.map { "${source.name}: $it" } +
            output.unread
                .groupingBy { it.reason }
                .eachCount()
                .map { [reason, count] -> "${source.name}: $count unread items: $reason" }
    }
}

/** The old Binance importer kept the symbol in a fan-out request's URL but did not keep the public pair catalogue. */
private fun Given.Download.recordedAnswers(strategy: Strategy): List<Pair<String, String>> {
    if (strategy.name != "Binance" || answers.any { "/api/v3/exchangeInfo" in it.first }) return answers
    val quotes =
        strategy.requests
            .single { it.name == "trades" }
            .conditions
            .last()
            .isAny
            .orEmpty()
            .filterIsInstance<Value.Text>()
            .map { it.template }
            .sortedByDescending { it.length }
    val pairs =
        answers
            .mapNotNull { [url, _] ->
                if ("/api/v3/myTrades?" !in url) return@mapNotNull null
                val symbol = url.substringAfter("fv=", "").substringBefore('&').takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val quote = quotes.firstOrNull { symbol.endsWith(it) && symbol.length > it.length } ?: return@mapNotNull null
                JsonObject(
                    mapOf(
                        "symbol" to JsonPrimitive(symbol),
                        "baseAsset" to JsonPrimitive(symbol.removeSuffix(quote)),
                        "quoteAsset" to JsonPrimitive(quote),
                    ),
                )
            }.distinct()
    return listOf("https://api.binance.com/api/v3/exchangeInfo" to JsonObject(mapOf("symbols" to JsonArray(pairs))).toString()) + answers
}
