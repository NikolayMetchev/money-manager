package com.moneymanager.test.comparison

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.readFile
import kotlin.time.Instant

internal val FILE_TIME = Instant.parse("2026-12-01T00:00:00Z")

internal suspend fun Gift.readFiles(): List<FileBatch>? =
    sources
        .map { source ->
            if (source !is Given.File) return null
            val account = source.account?.let { AccountRecord(listOf(Fact(it)), emptyList()) }
            val reading = readFile(SourceFile(source.name, source.content, account), FILE_TIME) as? FileReading.Read ?: return null
            // v2 reads a scenario only once it reads every row of every file.
            reading.file.takeIf { it.batch.unread.isEmpty() } ?: return null
        }.distinctBy { it.batch.source }

val newApp =
    NewApp { gift ->
        val files = gift.readFiles() ?: return@NewApp null
        withInMemoryLedger { database ->
            database.applyRequest(ImportRequest(files, FILE_TIME)).requireSaved()
            Balances(
                database.ledgerQueries
                    .allLegs()
                    .awaitAsList()
                    .map { Holding(it.account, it.asset) to BigDecimal(it.amount) },
            )
        }
    }

/** Why v2 doesn't read each file of the gift that it doesn't read yet, one line each. */
internal suspend fun Gift.unreadFiles(): List<String> =
    sources.filterIsInstance<Given.File>().mapNotNull { source ->
        val account = source.account?.let { AccountRecord(listOf(Fact(it)), emptyList()) }
        when (val reading = readFile(SourceFile(source.name, source.content, account), FILE_TIME)) {
            is FileReading.Read -> {
                reading.file.batch.unread
                    .takeIf { it.isNotEmpty() }
                    ?.let { "${source.name}: ${it.size} rows unread, the first ${it.first()}" }
            }

            else -> {
                "${source.name}: $reading"
            }
        }
    }
