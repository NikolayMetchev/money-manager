package com.moneymanager.database.repository.write

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.csv.CsvTableManager
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.SqliteRowRef
import com.moneymanager.domain.model.csv.CsvRowLink
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.SqliteImportFile
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.write.CsvImportWriteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

class CsvImportWriteRepositoryImpl(
    private val database: MoneyManagerDatabaseWrapper,
    private val deviceId: DeviceId,
    reader: CsvImportReadRepository,
    private val coroutineContext: CoroutineContext = Dispatchers.Default,
) : CsvImportWriteRepository,
    CsvImportReadRepository by reader {
    private val csvImportSelectQueries = database.csvImportSelectQueries
    private val csvImportWriteQueries = database.csvImportWriteQueries
    private val tableManager = CsvTableManager(database)

    override suspend fun createImport(
        fileName: String,
        headers: List<String>,
        rows: List<List<String>>,
        fileChecksum: String,
        fileLastModified: Instant,
        xlsxBytes: ByteArray?,
        xlsxWorksheetName: String?,
        pdf: PdfImportSource?,
        sqlite: SqliteImportFile?,
    ): CsvImportId =
        withContext(coroutineContext) {
            database.transactionWithResult {
                val importId = CsvImportId(Uuid.random())
                val tableName = "csv_import_${importId.id.toHexString().take(8)}"
                val columnCount = headers.size
                val timestamp = Clock.System.now()

                tableManager.createCsvTable(tableName, columnCount)
                tableManager.insertRowsBatch(tableName, rows, columnCount)

                csvImportWriteQueries.insertImport(
                    id = importId.id.toString(),
                    table_name = tableName,
                    original_file_name = fileName,
                    import_timestamp = timestamp.toEpochMilliseconds(),
                    row_count = rows.size.toLong(),
                    column_count = columnCount.toLong(),
                    device_id = deviceId.id,
                    file_checksum = fileChecksum,
                    file_last_modified = fileLastModified.toEpochMilliseconds(),
                )

                headers.forEachIndexed { index, header ->
                    val columnId = Uuid.random()
                    csvImportWriteQueries.insertColumn(
                        id = columnId.toString(),
                        import_id = importId.id.toString(),
                        column_index = index.toLong(),
                        original_name = header,
                    )
                }

                if (xlsxBytes != null && xlsxWorksheetName != null) {
                    csvImportWriteQueries.insertXlsxBlob(
                        csv_import_id = importId.id.toString(),
                        file_bytes = xlsxBytes,
                        worksheet_name = xlsxWorksheetName,
                    )
                }
                sqlite?.let { storeSqlite(importId.id.toString(), it, headers, rows) }
                pdf?.let { storePdf(importId.id.toString(), it) }

                importId
            }
        }

    override suspend fun restageImport(
        id: CsvImportId,
        headers: List<String>,
        rows: List<List<String>>,
        worksheetName: String?,
        pdfRulesHash: String?,
        sqliteQuery: String?,
    ): Unit =
        withContext(coroutineContext) {
            database.transaction {
                val import =
                    csvImportSelectQueries.selectImportById(id.id.toString()).awaitAsOneOrNull()
                        ?: return@transaction
                require(sqliteQuery == null || import.last_applied_at == null) {
                    "This SQLite file was already imported. Unimport it before changing its query."
                }
                val columnCount = headers.size

                // Recreate the dynamic table with the new column shape and rows. The row_index sequence
                // restarts, so any previously written per-row errors are stale — clear them.
                tableManager.dropCsvTable(import.table_name)
                tableManager.createCsvTable(import.table_name, columnCount)
                tableManager.insertRowsBatch(import.table_name, rows, columnCount)

                csvImportWriteQueries.deleteColumnsByImportId(id.id.toString())
                headers.forEachIndexed { index, header ->
                    csvImportWriteQueries.insertColumn(
                        id = Uuid.random().toString(),
                        import_id = id.id.toString(),
                        column_index = index.toLong(),
                        original_name = header,
                    )
                }

                csvImportWriteQueries.deleteErrorsByImportId(id.id.toString())
                csvImportWriteQueries.updateImportCounts(
                    row_count = rows.size.toLong(),
                    column_count = columnCount.toLong(),
                    id = id.id.toString(),
                )
                worksheetName?.let {
                    csvImportWriteQueries.updateXlsxBlobWorksheet(worksheet_name = it, csv_import_id = id.id.toString())
                }
                sqliteQuery?.let {
                    csvImportWriteQueries.updateSqliteQuery(it, id.id.toString())
                    storeSqliteRefs(id.id.toString(), headers, rows)
                }
                csvImportWriteQueries.updatePdfStagedRulesHash(pdfRulesHash, id.id.toString())
            }
        }

    override suspend fun repopulateImport(
        id: CsvImportId,
        headers: List<String>,
        rows: List<List<String>>,
        fileChecksum: String,
        fileLastModified: Instant,
        carriedRows: List<CsvRowLink>,
        rowIndexRemap: Map<Long, Long>,
        xlsxBytes: ByteArray?,
        pdf: PdfImportSource?,
        sqlite: SqliteImportFile?,
    ): Unit =
        withContext(coroutineContext) {
            database.transaction {
                val import =
                    csvImportSelectQueries.selectImportById(id.id.toString()).awaitAsOneOrNull()
                        ?: return@transaction
                val importId = id.id.toString()

                // Dropping an AUTOINCREMENT table also drops its sequence, so the new rows number from 1 in
                // order — the indexes the caller computed carriedRows and rowIndexRemap against.
                tableManager.dropCsvTable(import.table_name)
                tableManager.createCsvTable(import.table_name, headers.size)
                tableManager.insertRowsBatch(import.table_name, rows, headers.size)
                carriedRows.forEach { link ->
                    tableManager.updateRowStatus(import.table_name, link.rowIndex, link.status.name)
                }

                csvImportWriteQueries.deleteColumnsByImportId(importId)
                headers.forEachIndexed { index, header ->
                    csvImportWriteQueries.insertColumn(
                        id = Uuid.random().toString(),
                        import_id = importId,
                        column_index = index.toLong(),
                        original_name = header,
                    )
                }
                csvImportWriteQueries.updateImportCounts(
                    row_count = rows.size.toLong(),
                    column_count = headers.size.toLong(),
                    id = importId,
                )
                csvImportWriteQueries.updateImportFile(fileChecksum, fileLastModified.toEpochMilliseconds(), importId)
                csvImportWriteQueries.deleteErrorsByImportId(importId)

                csvImportWriteQueries.parkEntitySourceRows(importId)
                rowIndexRemap.forEach { [oldIndex, newIndex] ->
                    csvImportWriteQueries.moveEntitySourceRow(newIndex = newIndex, importId = importId, oldIndex = oldIndex)
                }
                csvImportWriteQueries.clearParkedEntitySourceRows(importId)

                csvImportWriteQueries.parkRecordRows(importId)
                rowIndexRemap.forEach { [oldIndex, newIndex] ->
                    csvImportWriteQueries.moveRecordRow(newIndex = newIndex, importId = importId, oldIndex = oldIndex)
                }
                csvImportWriteQueries.deleteParkedRecordObservations(importId)
                csvImportWriteQueries.deleteParkedRecords(importId)

                xlsxBytes?.let { csvImportWriteQueries.updateXlsxBlobBytes(it, importId) }
                sqlite?.let { storeSqlite(importId, it, headers, rows) }
                pdf?.let { storePdf(importId, it) }
            }
        }

    private suspend fun storeSqlite(
        id: String,
        file: SqliteImportFile,
        headers: List<String>,
        rows: List<List<String>>,
    ) {
        csvImportWriteQueries.storeSqliteFile(id, file.bytes)
        val query = file.stagedQuery
        if (query == null) {
            csvImportWriteQueries.clearSqliteQuery(id)
        } else {
            csvImportWriteQueries.updateSqliteQuery(query, id)
        }
        storeSqliteRefs(id, headers, rows)
    }

    private suspend fun storeSqliteRefs(
        id: String,
        headers: List<String>,
        rows: List<List<String>>,
    ) {
        csvImportWriteQueries.clearSqliteRefs(id)
        val index = headers.indexOf(SqliteRowRef.COLUMN)
        rows.forEachIndexed { i, row ->
            val json = row[index]
            require(Json.decodeFromString<List<SqliteRowRef>>(json).isNotEmpty()) {
                "SQLite result row ${i + 1} has no source row"
            }
            csvImportWriteQueries.insertSqliteRefs(id, i + 1L, json)
        }
    }

    private suspend fun storePdf(
        importId: String,
        pdf: PdfImportSource,
    ) {
        csvImportWriteQueries.insertOrReplacePdfBlob(importId, pdf.fileBytes)
        csvImportWriteQueries.updatePdfStagedRulesHash(pdf.stagedRulesHash, importId)
        csvImportWriteQueries.deletePdfLines(importId)
        if (pdf.typedByHand) {
            csvImportWriteQueries.insertOrReplacePdfTyped(importId, Clock.System.now().toEpochMilliseconds())
        } else {
            csvImportWriteQueries.deletePdfTyped(importId)
        }
        pdf.lines.forEach { line ->
            csvImportWriteQueries.insertPdfLine(importId, line.page.toLong(), line.line.toLong(), line.text)
        }
    }

    override suspend fun deleteImport(id: CsvImportId): Unit =
        withContext(coroutineContext) {
            val import =
                csvImportSelectQueries.selectImportById(id.id.toString()).awaitAsOneOrNull()
                    ?: return@withContext

            database.transaction {
                // A file staged from an import folder references this import; forget the file too, so the
                // delete isn't blocked and the next scan of that folder stages the file again.
                csvImportWriteQueries.deleteDirectoryFilesForImport(id.id.toString())
                csvImportWriteQueries.deleteImportRecordObservations(id.id.toString())
                csvImportWriteQueries.deleteImportRecords(id.id.toString())

                tableManager.dropCsvTable(import.table_name)

                // Delete column metadata (cascades from import delete, but be explicit)
                csvImportWriteQueries.deleteColumnsByImportId(id.id.toString())

                csvImportWriteQueries.deleteImport(id.id.toString())
            }
        }

    override suspend fun resetToUnimported(id: CsvImportId): Unit =
        withContext(coroutineContext) {
            val import =
                csvImportSelectQueries.selectImportById(id.id.toString()).awaitAsOneOrNull()
                    ?: return@withContext

            database.transaction {
                tableManager.resetAllRowStatuses(import.table_name)
                csvImportWriteQueries.deleteErrorsByImportId(id.id.toString())
                csvImportWriteQueries.deleteApplicationsByImportId(id.id.toString())
                // Unimporting is a sync with no records: the file reports nothing until its next import records it again.
                csvImportWriteQueries.deleteImportRecordObservations(id.id.toString())
                csvImportWriteQueries.deleteImportRecords(id.id.toString())
            }
        }

    override suspend fun setImportIgnored(
        id: CsvImportId,
        ignored: Boolean,
    ): Unit =
        withContext(coroutineContext) {
            csvImportWriteQueries.setImportIgnored(if (ignored) 1L else 0L, id.id.toString())
        }

    override suspend fun setOriginalFileName(
        id: CsvImportId,
        fileName: String,
    ): Unit =
        withContext(coroutineContext) {
            csvImportWriteQueries.setOriginalFileName(fileName, id.id.toString())
        }

    override suspend fun updateRowStatusesBatch(
        id: CsvImportId,
        status: String,
        rowIndexes: Collection<Long>,
    ): Unit =
        withContext(coroutineContext) {
            if (rowIndexes.isEmpty()) return@withContext

            val import =
                csvImportSelectQueries.selectImportById(id.id.toString()).awaitAsOneOrNull()
                    ?: return@withContext

            database.transaction {
                rowIndexes.forEach { rowIndex ->
                    tableManager.updateRowStatus(import.table_name, rowIndex, status)
                }
            }
        }

    override suspend fun reserveForRerun(
        id: CsvImportId,
        unhashed: String,
    ): Unit =
        withContext(coroutineContext) {
            val import =
                csvImportSelectQueries.selectImportById(id.id.toString()).awaitAsOneOrNull()
                    ?: return@withContext
            database.transaction {
                database.observationWriteQueries.reserveCsvImport(id.id.toString())
                database.reportedBalanceWriteQueries.reserveCsvImport(id.id.toString())
                csvImportWriteQueries.unhashImportRecords(unhashed, id.id.toString())
                tableManager.resetAllRowStatuses(import.table_name)
            }
        }

    override suspend fun saveErrors(
        id: CsvImportId,
        errors: Map<Long, String>,
    ): Unit =
        withContext(coroutineContext) {
            if (errors.isEmpty()) return@withContext
            val timestamp = Clock.System.now().toEpochMilliseconds()
            database.transaction {
                errors.forEach { [rowIndex, errorMessage] ->
                    csvImportWriteQueries.insertOrReplaceError(
                        csv_import_id = id.id.toString(),
                        row_index = rowIndex,
                        error_message = errorMessage,
                        error_timestamp = timestamp,
                    )
                }
            }
        }

    override suspend fun clearError(
        id: CsvImportId,
        rowIndex: Long,
    ): Unit =
        withContext(coroutineContext) {
            csvImportWriteQueries.deleteError(
                csv_import_id = id.id.toString(),
                row_index = rowIndex,
            )
        }

    override suspend fun clearErrors(
        id: CsvImportId,
        rowIndexes: Collection<Long>,
    ): Unit =
        withContext(coroutineContext) {
            if (rowIndexes.isEmpty()) return@withContext

            database.transaction {
                rowIndexes.forEach { rowIndex ->
                    csvImportWriteQueries.deleteError(
                        csv_import_id = id.id.toString(),
                        row_index = rowIndex,
                    )
                }
            }
        }

    override suspend fun recordImportApplication(
        id: CsvImportId,
        strategyId: CsvImportStrategyId,
        strategyName: String,
        appliedAt: Instant,
        accountId: AccountId?,
        currencyId: CurrencyId?,
    ): Unit =
        withContext(coroutineContext) {
            database.recordCsvApplication(id, strategyId, strategyName, appliedAt, accountId, currencyId)
        }
}

internal suspend fun MoneyManagerDatabaseWrapper.recordCsvApplication(
    id: CsvImportId,
    strategyId: CsvImportStrategyId,
    strategyName: String,
    appliedAt: Instant,
    accountId: AccountId?,
    currencyId: CurrencyId?,
) {
    csvImportWriteQueries.insertApplication(
        id = Uuid.random().toString(),
        csv_import_id = id.id.toString(),
        strategy_id = strategyId.id.toString(),
        strategy_name = strategyName,
        applied_at = appliedAt.toEpochMilliseconds(),
        account_id = accountId?.id,
        currency_id = currencyId?.id,
    )
}
