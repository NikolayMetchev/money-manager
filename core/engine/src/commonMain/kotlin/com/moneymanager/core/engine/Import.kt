package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.calendarForAccount
import com.moneymanager.core.db.preserveTransactionVersion
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.PersonRecord
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.TransactionIdentifier
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Import both files in one transaction. Returns whether the database changed. */
suspend fun MoneyManagerDatabase.importFiles(request: ImportRequest): Boolean {
    val checked = checkBatches(request)
    val identities = checked.associateWith { it.readingIdentity() }
    return this.transactionWithResult {
        applyImport(ImportRequest(checked, request.time), identities).addedFiles > 0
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
    private val request: ImportRequest,
    private val identities: Map<FileBatch, ReadingIdentity>,
) {
    /** Commits exactly the previewed plan. A newer database mark invalidates it. */
    suspend fun confirm(): Boolean =
        database.transactionWithResult {
            check(database.ledgerQueries.mark().awaitAsOne() == mark) { "The database changed after the preview" }
            database.applyImport(request, identities).addedFiles > 0
        }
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
    val identities = checked.associateWith { it.readingIdentity() }
    return this.transactionWithResult {
        val mark = ledgerQueries.mark().awaitAsOne()
        val prepared = ImportRequest(checked, request.time)
        val report = applyImport(prepared, identities)
        rollback(ImportPreview(report, mark, this@previewImport, prepared, identities))
    }
}

private suspend fun MoneyManagerDatabase.applyImport(
    request: ImportRequest,
    identities: Map<FileBatch, ReadingIdentity>,
): ImportReport {
    val newFiles =
        request.files.filter { file ->
            val source = filesQueries.fileByChecksum(file.batch.source.value).awaitAsOneOrNull()
            if (source == null) {
                true
            } else {
                require(filesQueries.originalFile(source).awaitAsOne().contentEquals(file.original)) {
                    "File checksum identifies different content"
                }
                val stored = filesQueries.readingIdentity(source).awaitAsOneOrNull()
                val incoming = identities.getValue(file)
                stored?.layout != incoming.layout || stored.content != incoming.content ||
                    sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()
            }
        }
    if (newFiles.isEmpty()) {
        return ImportReport(
            0,
            0,
            ledgerQueries
                .matchedRecords()
                .awaitAsList()
                .map { it.transaction_id }
                .distinct()
                .size,
        )
    }
    return this.write(request, newFiles, identities)
}

private data class MatchingCalendar(
    val zone: TimeZone,
    val holidays: Set<LocalDate>,
)

internal suspend fun MoneyManagerDatabase.recordsForMatching(): List<Record> {
    val identifiers = matchingEvidenceQueries.allIdentifiers().awaitAsList().groupBy { it.record_id }
    val voided = decisionsQueries.voidedRecords().awaitAsList().toSet()
    val rowPlaces = ledgerQueries.matchingLineRows().awaitAsList().groupBy { it.line_id }
    val exchanged = ledgerQueries.exchangedLines().awaitAsList().toSet()
    val institutions = ledgerQueries.sourceInstitutions().awaitAsList().associate { it.checksum to it.institution }
    val through = entitiesQueries.allLineThrough().awaitAsList().groupBy({ it.record_line_id }, { Via(it.account_id, it.name) })
    val subLines =
        attributesQueries
            .allSubLines()
            .awaitAsList()
            .groupBy({ it.record_line_id }, { SubLine(it.description, fromLedgerUnits(it.amount)) })
    val calendars = mutableMapOf<Long, MatchingCalendar>()
    val accountCalendars = mutableMapOf<Long, Long?>()
    val default = settingsQueries.defaultLocation().awaitAsOneOrNull()
    return ledgerQueries.recordsForMatching().awaitAsList().filterNot { it.id in voided }.groupBy { it.id }.map { [id, lines] ->
        val first = lines.first()
        val own = lines.firstOrNull { it.standing == "OWN" }
        val calendarId = own?.account_id?.let { accountCalendars.getOrPut(it) { this.calendarForAccount(it) } } ?: default
        val calendar =
            calendarId?.let { calendar ->
                calendars.getOrPut(calendar) {
                    val info = settingsQueries.calendarById(calendar).awaitAsOne()
                    MatchingCalendar(
                        TimeZone.of(info.time_zone),
                        settingsQueries
                            .calendarHolidays(calendar)
                            .awaitAsList()
                            .map(LocalDate::parse)
                            .toSet(),
                    )
                }
            }
        val instant = first.instant?.let(Instant::parse)
        Record(
            SourceKey(first.checksum),
            if (instant != null && calendar != null) instant.toLocalDateTime(calendar.zone).date.toString() else first.event_date,
            first.description,
            lines.map {
                Line(
                    if (it.standing == "OWN") Standing.Own else Standing.Claimed,
                    Movement(it.account, it.asset, BigDecimal(it.amount), accountId = it.account_id, assetId = it.asset_id),
                    rows =
                        rowPlaces[it.line_id]
                            .orEmpty()
                            .map { place -> SourceRow(place.sheet.toInt(), place.row_number.toInt()) }
                            .toSet(),
                    id = it.line_id,
                    exchanged = it.line_id in exchanged,
                    subLines = subLines[it.line_id].orEmpty(),
                    through = through[it.line_id].orEmpty(),
                )
            },
            id = id,
            identifiers = identifiers[id].orEmpty().map { TransactionIdentifier(it.name, it.identifier_value) }.toSet(),
            window = first.business_days?.toInt(),
            instant = instant,
            producedAt = Instant.parse(first.produced_at),
            holidays = calendar?.holidays.orEmpty(),
            institution = institutions[first.checksum],
        )
    }
}

/** Works out every transaction again. Events whose records disagree are set aside instead. */
internal suspend fun MoneyManagerDatabase.concludeAll(): List<Conclusion> {
    ledgerQueries.clearWorkedOutSetAside(WORKED_OUT_SET_ASIDE)
    val feeAccounts = entitiesQueries.feeAccounts().awaitAsList().associate { it.account_id to FeeAccount(it.fee_account_id, it.name) }
    val conclusions = match(recordsForMatching()).map { conclude(it, feeAccounts) }
    for (conclusion in conclusions) {
        conclusion.setAside?.let { reason -> conclusion.records.forEach { ledgerQueries.setAside(it.id, reason) } }
    }
    return checkTransactions(conclusions.filter { it.setAside == null })
}

private suspend fun MoneyManagerDatabase.write(
    request: ImportRequest,
    files: List<FileBatch>,
    identities: Map<FileBatch, ReadingIdentity>,
): ImportReport {
    val queries = ledgerQueries
    queries.insertChange(request.time.toString())
    val change = queries.lastId().awaitAsOne()
    val readingAccounts = mutableMapOf<Long, Long>()
    val existing = this.matchedRecordSets()
    val changedTransactions = mutableSetOf<Long>()
    val oldEntities = mutableListOf<Long>()
    for (file in files) {
        val identity = identities.getValue(file)
        val previousSource = filesQueries.fileByChecksum(file.batch.source.value).awaitAsOneOrNull()
        val source: Long
        val records: List<Record>
        val coordinatesValid: Boolean
        if (previousSource == null) {
            queries.insertSource(file.batch.producedAt.toString())
            source = queries.lastId().awaitAsOne()
            queries.insertFile(source, file.fileName, file.batch.source.value)
            filesQueries.insertBlob(source, file.original)
            coordinatesValid = false
            records = recognise(file)
        } else {
            source = previousSource
            val stored = this.storedRecords(source, file.batch.source)
            val storedIds = stored.map { it.id }.toSet()
            for ([ids, transaction] in existing) {
                if (ids.any { it in storedIds }) {
                    this.preserveTransactionVersion(transaction, change)
                    changedTransactions.add(transaction)
                }
            }
            coordinatesValid = filesQueries.readingIdentity(source).awaitAsOneOrNull()?.layout == identity.layout
            records = this.prepareReplacement(source, stored, recognise(file), coordinatesValid, change)
            queries.updateSourceTime(file.batch.producedAt.toString(), source)
            sourceLifecycleQueries.restoreSource(source)
            filesQueries.clearRowErrors(source)
            entitiesQueries.clearSourceInstitution(source)
            assetsQueries.clearCatalog(source)
            oldEntities.addAll(entitiesQueries.sourceEntityRecords(source).awaitAsList())
            if (!coordinatesValid) filesQueries.clearSheets(source)
        }
        filesQueries.saveReadingIdentity(source, identity.layout, identity.content)
        if (file.batch.catalogue) assetsQueries.insertCatalog(source)
        val rowsBySheet = file.rows.entries.groupBy { it.key.sheet }
        if (!coordinatesValid) {
            for (sheet in rowsBySheet.keys + file.sheets.keys) {
                val content = file.sheets[sheet]
                filesQueries.insertSheet(source, sheet.toLong(), content?.name ?: file.fileName)
                val columns = content?.columns ?: List(rowsBySheet[sheet].orEmpty().maxOfOrNull { it.value.size } ?: 0) { "" }
                columns.forEachIndexed { index, name -> filesQueries.insertColumn(source, sheet.toLong(), index.toLong(), name) }
            }
        }
        queries.linkChange(change, source)
        file.batch.reading.institution
            ?.let { entitiesQueries.setSourceInstitution(source, it) }
        val storedStrategy = strategiesQueries.strategyByName(file.batch.reading.strategy).awaitAsOneOrNull()
        storedStrategy?.let { strategy ->
            strategiesQueries.recordReading(change, source, strategy.id)
            file.batch.reading.institution
                ?.let { strategiesQueries.recordReadingInstitution(change, source, it) }
            file.batch.matchingWindow?.let { strategiesQueries.recordReadingWindow(change, source, it.businessDays.toLong()) }
        }
        if (!coordinatesValid) {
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
        }
        for (unread in file.batch.unread) {
            filesQueries.recordRowError(source, unread.row.sheet.toLong(), unread.row.row.toLong(), unread.reason)
        }
        val writer = ReportedEntityWriter(this, source)
        val readingAccount =
            file.batch.reading.account
                ?.let { writer.storeAccount(it) }
        if (readingAccount != null && storedStrategy != null) readingAccounts[source] = readingAccount
        for (entity in file.batch.entities) {
            when (entity) {
                is AccountRecord -> writer.storeAccount(entity)
                is PersonRecord -> writer.storePerson(entity)
                is AssetRecord -> writer.storeAsset(entity)
            }
        }
        for (record in records) storeRecord(source, record, writer, file.batch.reading.holder)
    }

    this.refreshAccountRecognition(change)
    this.refreshAssetRecognition(change)
    if (oldEntities.isNotEmpty()) {
        for (entity in oldEntities) entitiesQueries.removeEntityRecord(entity)
        this.refreshAccountRecognition(change)
        this.refreshAssetRecognition(change)
    }
    for ([source, record] in readingAccounts) {
        entitiesQueries.recordEntity(record).awaitAsOneOrNull()?.let { strategiesQueries.recordReadingAccount(change, source, it) }
    }
    val conclusions = this.concludeAll()
    replaceConclusions(conclusions, change, existing, changedTransactions)
    this.cleanupUnusedAccountPeople()
    this.cleanupUnusedAssets()
    queries.renewMark()
    return ImportReport(files.size, files.sumOf { it.batch.unread.size }, conclusions.size)
}

private suspend fun MoneyManagerDatabase.matchedRecordSets(): Map<Set<Long>, Long> =
    ledgerQueries
        .matchedRecords()
        .awaitAsList()
        .groupBy { it.transaction_id }
        .map { [transaction, matched] -> matched.map { it.record_id }.toSet() to transaction }
        .toMap()

internal suspend fun MoneyManagerDatabase.replaceConclusions(
    conclusions: List<Conclusion>,
    change: Long,
    previousSets: Map<Set<Long>, Long>? = null,
    changedTransactions: Set<Long> = emptySet(),
) {
    val queries = this.ledgerQueries
    val existing = previousSets ?: this.matchedRecordSets()
    val unchanged = conclusions.map { conclusion -> conclusion.records.map { it.id }.toSet() }.toSet()
    for (transaction in existing.filterKeys { it !in unchanged }.values) {
        if (transaction !in changedTransactions) this.preserveTransactionVersion(transaction, change)
        queries.deleteTransaction(transaction)
    }

    for (conclusion in conclusions) {
        val saved = conclusion.records
        val previous = existing[saved.map { it.id }.toSet()]
        val transaction =
            if (previous != null) {
                val old =
                    queries
                        .transactionLegsWithAccounts(previous)
                        .awaitAsList()
                        .map { Movement(it.account, it.asset, BigDecimal(it.amount), accountId = it.account_id, assetId = it.asset_id) }
                if (previous !in changedTransactions &&
                    old.groupingBy { it }.eachCount() == conclusion.movements.groupingBy { it }.eachCount()
                ) {
                    continue
                }
                if (previous !in changedTransactions) this.preserveTransactionVersion(previous, change)
                queries.deleteTransactionLegs(previous)
                queries.updateTransactionDate(saved.minOf { it.date }, previous)
                previous
            } else {
                queries.insertTransaction(saved.minOf { it.date })
                val id = queries.lastId().awaitAsOne()
                saved.forEach { queries.matchRecord(it.id, id) }
                id
            }
        val matched = mutableSetOf<Long>()
        for (leg in conclusion.legs) {
            val movement = leg.movement
            queries.insertLeg(transaction, movement.account, movement.asset, movement.amount.toString())
            val legId = queries.lastId().awaitAsOne()
            movement.accountId?.let { entitiesQueries.saveLegAccount(legId, it) }
            movement.assetId?.let { assetsQueries.saveLegAsset(legId, it) }
            leg.lines.filter { matched.add(it.id) }.forEach { queries.matchLine(it.id, legId) }
            leg.subLines.forEachIndexed { position, sub ->
                queries.insertSubLeg(legId, position.toLong(), sub.description, sub.amount.toLedgerUnits())
            }
            leg.workedOut?.let { queries.saveWorkedOut(legId, it) }
        }
    }
}

private suspend fun MoneyManagerDatabase.storeRecord(
    source: Long,
    record: Record,
    writer: ReportedEntityWriter,
    holder: String?,
) {
    val queries = this.ledgerQueries
    val attributes = this.attributesQueries
    val evidence = this.matchingEvidenceQueries
    val id =
        if (record.id == 0L) {
            queries.insertRecord(source, record.date, record.description)
            queries.lastId().awaitAsOne()
        } else {
            queries.updateRecord(record.date, record.description, record.id)
            record.id
        }
    for ([name, value] in record.attributes) {
        attributes.insertAttributeName(name)
        attributes.saveRecordAttribute(id, attributes.attributeNameId(name).awaitAsOne(), value)
    }
    record.window?.let { evidence.saveWindow(id, it.toLong()) }
    record.instant?.let { evidence.saveInstant(id, it.toString()) }
    for (identifier in record.identifiers) {
        evidence.insertIdentifierType(identifier.type)
        evidence.saveIdentifier(id, identifier.value, identifier.type)
    }
    record.lines.forEachIndexed { position, line ->
        val standing = if (line.standing == Standing.Own) "OWN" else "CLAIMED"
        val [account, asset, amount] = line.movement
        val lineId =
            if (line.id == 0L) {
                queries.insertLine(id, source, position.toLong(), standing, account, asset, amount.toString())
                queries.lastId().awaitAsOne()
            } else {
                queries.updateLine(position.toLong(), standing, account, asset, amount.toString(), line.id)
                line.id
            }
        assetsQueries.saveLineAssetRecord(lineId, writer.storeAsset(checkNotNull(line.reportedAsset)))
        queries.clearLineExchanged(lineId)
        attributesQueries.clearSubLines(lineId)
        line.subLines.forEachIndexed { index, sub ->
            attributesQueries.saveSubLine(lineId, index.toLong(), sub.description, sub.amount.toLedgerUnits())
        }
        if (line.exchanged) queries.markLineExchanged(lineId)
        for (row in line.rows) queries.linkRow(lineId, source, row.sheet.toLong(), row.row.toLong())
        for (cell in line.cells.distinct()) {
            queries
                .linkCell(lineId, source, cell.sheet.toLong(), cell.row.toLong(), cell.column.toLong())
        }
        line.reportedAccount?.let { reported ->
            val account =
                if (line.standing == Standing.Own && holder != null && reported.owners.isEmpty()) {
                    reported.copy(owners = listOf(Fact(PersonRecord(listOf(Fact(holder))))))
                } else {
                    reported
                }
            writer.storeAccount(account)?.let { entitiesQueries.saveLineAccountRecord(lineId, it) }
        }
    }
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
