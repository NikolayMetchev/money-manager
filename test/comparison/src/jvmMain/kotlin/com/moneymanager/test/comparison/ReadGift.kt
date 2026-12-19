package com.moneymanager.test.comparison

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.strategy.CsvFile
import com.moneymanager.core.strategy.readCsvFile
import kotlin.time.Instant

internal val FILE_TIME = Instant.parse("2026-12-01T00:00:00Z")

internal suspend fun Gift.readFiles(): List<FileBatch>? =
    sources
        .map { source ->
            if (source !is Given.File) return null
            readCsvFile(CsvFile(source.name, source.content, source.account), FILE_TIME) ?: return null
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
