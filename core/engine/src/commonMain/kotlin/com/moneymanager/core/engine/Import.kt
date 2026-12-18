package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.preserveTransactionVersion
import com.moneymanager.core.db.sql.AttributesQueries
import com.moneymanager.core.db.sql.LedgerQueries
import com.moneymanager.core.db.sql.MatchingEvidenceQueries
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.TransactionIdentifier
import kotlin.time.Instant

/** Import both files in one transaction. Returns whether the database changed. */
suspend fun MoneyManagerDatabase.importFiles(request: ImportRequest): Boolean {
    val checked = checkBatches(request)
    return this.transactionWithResult {
        applyImport(prepareImport(checked, request.time))
    }
}

data class ImportReport(
    val addedFiles: Int,
    val unreadRows: Int,
    val projectedTransactions: Int,
)

class ImportPreview internal constructor(
    val report: ImportReport,
    private val mark: String,
    private val database: MoneyManagerDatabase,
    private val plan: PreparedImport,
) {
    /** Commits exactly the previewed plan. A newer database mark invalidates it. */
    suspend fun confirm(): Boolean =
        database.transactionWithResult {
            check(database.ledgerQueries.mark().awaitAsOne() == mark) { "The database changed after the preview" }
            database.applyImport(plan)
        }
}

internal data class PreparedImport(
    val request: ImportRequest,
    val pending: List<Record>,
    val conclusions: List<Conclusion>,
) {
    val report = ImportReport(request.files.size, request.files.sumOf { it.batch.unread.size }, conclusions.size)
}

suspend fun MoneyManagerDatabase.previewImport(request: ImportRequest): ImportPreview {
    val checked =
        checkBatches(request).map { file ->
            FileBatch(
                file.fileName,
                file.rows.mapValues { [_, values] -> values.toList() },
                file.batch.copy(unread = file.batch.unread.toList()),
                file.original.copyOf(),
                file.sheets.mapValues { [_, content] -> content.copy(columns = content.columns.toList()) },
                file.pdf?.let { pdf ->
                    pdf.copy(pages = pdf.pages.map { it.copy(lines = it.lines.toList()) }, cellOrigins = pdf.cellOrigins.toMap())
                },
                file.databaseRows.mapValues { [_, origins] -> origins.toSet() },
            )
        }
    return this.transactionWithResult {
        val plan = prepareImport(checked, request.time)
        ImportPreview(plan.report, ledgerQueries.mark().awaitAsOne(), this@previewImport, plan)
    }
}

private suspend fun MoneyManagerDatabase.prepareImport(
    files: List<FileBatch>,
    time: Instant,
): PreparedImport {
    val stored = this.recordsForMatching()
    val newFiles = compare(files, ledgerQueries.knownFiles().awaitAsList().toSet())
    val pending = newFiles.flatMap(::recognise)
    return PreparedImport(ImportRequest(newFiles, time), pending, checkTransactions(match(stored + pending).map(::conclude)))
}

private suspend fun MoneyManagerDatabase.applyImport(plan: PreparedImport): Boolean {
    if (plan.request.files.isEmpty()) return false
    this.write(plan.request, plan.request.files, plan.pending, plan.conclusions)
    return true
}

internal suspend fun MoneyManagerDatabase.recordsForMatching(): List<Record> {
    val identifiers = matchingEvidenceQueries.allIdentifiers().awaitAsList().groupBy { it.record_id }
    val voided = decisionsQueries.voidedRecords().awaitAsList().toSet()
    return ledgerQueries.recordsForMatching().awaitAsList().filterNot { it.id in voided }.groupBy { it.id }.map { [id, lines] ->
        val first = lines.first()
        Record(
            SourceKey(first.checksum),
            first.event_date,
            first.description,
            lines.map {
                Line(
                    if (it.standing == "OWN") Standing.Own else Standing.Claimed,
                    Movement(it.account, it.asset, BigDecimal(it.amount)),
                    id = it.line_id,
                )
            },
            id = id,
            identifiers = identifiers[id].orEmpty().map { TransactionIdentifier(it.name, it.identifier_value) }.toSet(),
            window = first.business_days?.toInt(),
            instant = first.instant?.let(Instant::parse),
            producedAt = Instant.parse(first.produced_at),
        )
    }
}

private suspend fun MoneyManagerDatabase.write(
    request: ImportRequest,
    files: List<FileBatch>,
    pending: List<Record>,
    conclusions: List<Conclusion>,
) {
    val queries = ledgerQueries
    queries.insertChange(request.time.toString())
    val change = queries.lastId().awaitAsOne()
    val records = mutableMapOf<Record, Record>()
    for (file in files) {
        queries.insertSource(file.batch.producedAt.toString())
        val source = queries.lastId().awaitAsOne()
        queries.insertFile(source, file.fileName, file.batch.source.value)
        filesQueries.insertBlob(source, file.original)
        val rowsBySheet = file.rows.entries.groupBy { it.key.sheet }
        for (sheet in rowsBySheet.keys + file.sheets.keys) {
            val content = file.sheets[sheet]
            filesQueries.insertSheet(source, sheet.toLong(), content?.name ?: file.fileName)
            val columns = content?.columns ?: List(rowsBySheet[sheet].orEmpty().maxOfOrNull { it.value.size } ?: 0) { "" }
            columns.forEachIndexed { index, name -> filesQueries.insertColumn(source, sheet.toLong(), index.toLong(), name) }
        }
        queries.linkChange(change, source)
        for ([row, cells] in file.rows) {
            queries.insertRow(source, row.sheet.toLong(), row.row.toLong())
            cells.forEachIndexed { column, value ->
                if (value.isNotEmpty()) queries.insertCell(source, row.sheet.toLong(), row.row.toLong(), column.toLong(), value)
            }
        }
        for ([row, origins] in file.databaseRows) {
            for (origin in origins) {
                filesQueries.rememberDatabaseRow(source, row.sheet.toLong(), row.row.toLong(), origin.table, origin.key)
            }
        }
        file.pdf?.let { pdf -> this.storePdf(source, change, rowsBySheet.keys + file.sheets.keys, pdf) }
        for (unread in file.batch.unread) {
            filesQueries.recordRowError(source, unread.row.sheet.toLong(), unread.row.row.toLong(), unread.reason)
        }
        for (record in pending.filter { it.source == file.batch.source }) {
            records[record] = storeRecord(queries, attributesQueries, matchingEvidenceQueries, source, record)
        }
    }

    replaceConclusions(conclusions, change, records)
    queries.renewMark()
}

internal suspend fun MoneyManagerDatabase.replaceConclusions(
    conclusions: List<Conclusion>,
    change: Long,
    records: Map<Record, Record> = emptyMap(),
) {
    val queries = this.ledgerQueries
    val existing =
        queries
            .matchedRecords()
            .awaitAsList()
            .groupBy { it.transaction_id }
            .map { [transaction, matched] -> matched.map { it.record_id }.toSet() to transaction }
            .toMap()
    val unchanged = conclusions.map { conclusion -> conclusion.records.map { it.id }.toSet() }.toSet()
    for (transaction in existing.filterKeys { it !in unchanged }.values) {
        this.preserveTransactionVersion(transaction, change)
        queries.deleteTransaction(transaction)
    }

    for (conclusion in conclusions) {
        if (conclusion.records.map { it.id }.toSet() in existing) continue
        val saved = conclusion.records.map { records[it] ?: it }
        queries.insertTransaction(saved.minOf { it.date })
        val transaction = queries.lastId().awaitAsOne()
        saved.forEach { queries.matchRecord(it.id, transaction) }
        for (movement in conclusion.legs) {
            queries.insertLeg(transaction, movement.account, movement.asset, movement.amount.toString())
            val leg = queries.lastId().awaitAsOne()
            saved.flatMap { it.lines }.filter { it.movement.sameAmountAs(movement) }.forEach { queries.matchLine(it.id, leg) }
        }
    }
}

private suspend fun storeRecord(
    queries: LedgerQueries,
    attributes: AttributesQueries,
    evidence: MatchingEvidenceQueries,
    source: Long,
    record: Record,
): Record {
    queries.insertRecord(source, record.date, record.description)
    val id = queries.lastId().awaitAsOne()
    for ((name, value) in record.attributes) {
        attributes.insertAttributeName(name)
        attributes.saveRecordAttribute(id, attributes.attributeNameId(name).awaitAsOne(), value)
    }
    record.window?.let { evidence.saveWindow(id, it.toLong()) }
    record.instant?.let { evidence.saveInstant(id, it.toString()) }
    for (identifier in record.identifiers) {
        evidence.insertIdentifierType(identifier.type)
        evidence.saveIdentifier(id, identifier.value, identifier.type)
    }
    val lines =
        record.lines.mapIndexed { position, line ->
            val standing = if (line.standing == Standing.Own) "OWN" else "CLAIMED"
            val [account, asset, amount] = line.movement
            queries.insertLine(id, source, position.toLong(), standing, account, asset, amount.toString())
            val lineId = queries.lastId().awaitAsOne()
            for (row in line.rows) queries.linkRow(lineId, source, row.sheet.toLong(), row.row.toLong())
            for (cell in line.cells.distinct()) {
                queries
                    .linkCell(lineId, source, cell.sheet.toLong(), cell.row.toLong(), cell.column.toLong())
            }
            line.copy(id = lineId)
        }
    return record.copy(id = id, lines = lines)
}

private suspend fun MoneyManagerDatabase.storePdf(
    source: Long,
    change: Long,
    sheets: Set<Int>,
    pdf: PdfContent,
) {
    val files = this.filesQueries
    files.insertPdfReading(source, change)
    val reading = ledgerQueries.lastId().awaitAsOne()
    for (sheet in sheets) files.setPdfSheet(source, sheet.toLong(), reading)
    pdf.pages.forEachIndexed { pageIndex, page ->
        val pageNumber = pageIndex.toLong()
        files.insertPdfPage(reading, pageNumber, page.method.name)
        page.tool?.let { files.rememberPdfPageTool(reading, pageNumber, it) }
        page.lines.forEachIndexed { lineIndex, line ->
            val lineNumber = lineIndex.toLong()
            files.insertPdfLine(reading, pageNumber, lineNumber, line.text)
            line.box?.let { files.insertPdfLineBox(reading, pageNumber, lineNumber, it.left, it.top, it.right, it.bottom) }
        }
    }
    for ([cell, address] in pdf.cellOrigins) {
        files
            .linkPdfCell(
                source,
                cell.sheet.toLong(),
                cell.row.toLong(),
                cell.column.toLong(),
                reading,
                address.page.toLong(),
                address.line.toLong(),
            )
    }
}
