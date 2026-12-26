package com.moneymanager.test.comparison

import com.moneymanager.core.db.registerConnection
import com.moneymanager.core.db.saveImportStrategy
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
import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Device
import com.moneymanager.core.model.Fact
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.strategy.Connection
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.builtInStrategies
import com.moneymanager.core.strategy.itemsByRequest
import com.moneymanager.core.strategy.read
import com.moneymanager.core.strategy.readFile
import com.moneymanager.core.strategy.replay
import kotlinx.serialization.json.JsonElement
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val FILE_TIME = Instant.parse("2026-12-01T00:00:00Z")
private val COMPARED_ON = Device("00000000-0000-0000-0000-000000000001", "Comparison")
private val CHANGED = ChangeStamp(FILE_TIME, COMPARED_ON)

internal suspend fun Gift.readFiles(): List<FileBatch>? =
    sources
        .filterIsInstance<Given.File>()
        .let { files ->
            // Each file is produced a moment after the one before, as files a person downloads one by one are: two produced at
            // the same moment that disagree are set aside.
            files.mapIndexed { index, file ->
                val reading = file.read(FILE_TIME - (files.size - index).seconds)
                val read = (reading as? FileReading.Read)?.file ?: return null
                if (read.batch.unread.isNotEmpty()) return null
                read
            }
        }.distinctBy { it.batch.source }

val newApp =
    NewApp { gift ->
        val files = gift.readFiles() ?: return@NewApp null
        replayFiles(gift, files)
    }

private suspend fun replayFiles(
    gift: Gift,
    files: List<FileBatch>,
): Balances? =
    withInMemoryLedger replay@{ database ->
        for ([name, digits] in gift.cards) {
            val account = database.createEntity(EntityKind.ACCOUNT, name, CHANGED)
            database.addEntityFacts(account, listOf(TypedFact.AccountId(AccountIdentifier.CardLastFour(digits))), CHANGED)
        }
        val downloads = mutableListOf<DownloadBatch>()
        val connections = mutableMapOf<String, Connection>()
        val earlier = mutableMapOf<String, Map<String, List<JsonElement>>>()
        for ([index, source] in gift.sources.filterIsInstance<Given.Download>().withIndex()) {
            val producedAt = FILE_TIME + index.seconds
            val strategy = builtInStrategies.singleOrNull { it.name == source.name && it.api != null } ?: return@replay null
            val connection =
                connections.getOrPut(source.name) {
                    val strategyId = database.saveImportStrategy(strategy.name, StrategyJson.write(strategy))
                    Connection(database.registerConnection(strategy.name, strategyId), strategy.name, strategy)
                }
            val previous = earlier[source.name].orEmpty()
            val download = strategy.replay(source.answers, producedAt, previous)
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
        database.applyRequest(ImportRequest(files, CHANGED, downloads = downloads)).requireSaved()
        // Read as the Accounts page reads them.
        Balances(
            AccountQueries(database).snapshot().accounts.flatMap { entry ->
                entry.balances.map { Holding(entry.account.name, it.asset.symbol) to it.value }
            },
        )
    }

private suspend fun Given.File.read(producedAt: Instant): FileReading {
    val account = account?.let { AccountRecord(listOf(Fact(it)), emptyList()) }
    return readFile(SourceFile(name, content, account), producedAt)
}
