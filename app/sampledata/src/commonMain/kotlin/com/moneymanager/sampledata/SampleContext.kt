package com.moneymanager.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.readFile
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Fact
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import kotlin.random.Random

internal class SampleContext(
    val database: LedgerDatabase,
    val dates: SampleDates,
    val random: Random,
    val seed: Int,
    val now: ChangeStamp,
) {
    suspend fun apply(request: ImportRequest) {
        database.applyRequest(request).requireSaved()
    }

    /** Reads a made-up file as a real one, which must be read in full. */
    suspend fun read(
        name: String,
        bytes: ByteArray,
        account: String? = null,
        typed: Map<Int, List<String>> = emptyMap(),
    ): FileBatch {
        val record = account?.let { AccountRecord(listOf(Fact(it)), emptyList()) }
        val reading = readFile(SourceFile(name, bytes, record, typed), now.time)
        check(reading is FileReading.Read) { "$name was not read: $reading" }
        check(
            reading.file.batch.unread
                .isEmpty(),
        ) { "$name has rows that were not read: ${reading.file.batch.unread}" }
        return reading.file
    }

    suspend fun entity(
        kind: String,
        name: String,
    ): Long =
        database.read.entitiesQueries
            .entitiesOfKind(kind)
            .awaitAsList()
            .firstOrNull { it.name == name }
            ?.id
            ?: error("No $kind called $name")

    suspend fun account(name: String): Long = entity("ACCOUNT", name)

    /** Found by its symbol, as the name an asset is shown by can change. */
    suspend fun asset(symbol: String): Long =
        database.read.entitiesQueries
            .entitiesOfKind("ASSET")
            .awaitAsList()
            .first {
                database.read.assetsQueries
                    .assetSymbol(it.id)
                    .awaitAsOne() == symbol
            }.id

    /** The record of the file [fileName] that is called [description]. */
    suspend fun record(
        fileName: String,
        description: String? = null,
    ): Long {
        val sources =
            database.read.reportQueries
                .reportSources()
                .awaitAsList()
                .filter { it.name == fileName }
                .map { it.source_id }
        return database.read.reportQueries
            .reportRecords()
            .awaitAsList()
            .first { it.source_id in sources && (description == null || it.description == description) }
            .id
    }

    suspend fun transactionOf(record: Long): Long =
        database.read.ledgerQueries
            .recordTransaction(record)
            .awaitAsOne()
}
