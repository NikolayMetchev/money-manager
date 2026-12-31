package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EntityRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.OrderRecord
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.PdfContent
import com.moneymanager.observationmatcher.Matched
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.displayNameOrNull
import com.moneymanager.observationmatcher.matchAll
import com.moneymanager.observationmatcher.toLedgerUnits
import com.moneymanager.tasks.saying
import com.moneymanager.tasks.step
import com.moneymanager.tasks.stepOf
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.Instant

/** Reads the request's files, skipping any already read the same way. */
internal suspend fun LedgerDatabase.applyImport(
    files: List<FileBatch>,
    time: ChangeStamp,
    identities: Map<FileBatch, ReadingIdentity>,
    downloads: List<DownloadBatch> = emptyList(),
    downloadIdentities: Map<SourceKey, String> = emptyMap(),
) {
    var checked = 0
    val newFiles =
        files.filter { file ->
            stepOf("Checking what is already there", checked++, files.size)
            val source = read.filesQueries.fileByChecksum(file.batch.source.value).awaitAsOneOrNull()
            if (source == null) {
                true
            } else {
                require(
                    read.filesQueries
                        .originalFile(source)
                        .awaitAsOne()
                        .contentEquals(file.original),
                ) {
                    "File checksum identifies different content"
                }
                val stored = read.filesQueries.readingIdentity(source).awaitAsOneOrNull()
                val incoming = identities.getValue(file)
                stored?.layout != incoming.layout || stored.content != incoming.content ||
                    read.sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()
            }
        }
    val newDownloads =
        downloads.filter { download ->
            val source = read.downloadsQueries.downloadByKey(download.batch.source.value).awaitAsOneOrNull() ?: return@filter true
            read.downloadsQueries.downloadReading(source).awaitAsOneOrNull() != downloadIdentities.getValue(download.batch.source) ||
                read.sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()
        }
    if (newFiles.isNotEmpty() || newDownloads.isNotEmpty()) {
        this.write(time, newFiles, identities, newDownloads, downloadIdentities)
    }
}

/** Works out every transaction again. Events whose records disagree are set aside instead. */
internal suspend fun LedgerDatabase.concludeAll(
    baseline: Baseline? = null,
    narrow: Boolean = false,
): WorkedOut {
    write.ledgerQueries.clearWorkedOutSetAside(WORKED_OUT_SET_ASIDE)
    val worked = step("Working out transactions") { workOut(baseline, narrow) }
    for (conclusion in worked.conclusions) {
        conclusion.setAside?.let { reason ->
            val event = conclusion.records.minOf { it.id }
            conclusion.records.forEach { write.ledgerQueries.setAside(it.id, reason, event) }
        }
    }
    step("Checking transactions") { checkTransactions(worked.counted) }
    return worked
}

/** What matching makes of the records: its suggestions too, so one pass gives both. */
internal class WorkedOut(
    val records: List<Record>,
    val matched: Matched,
    val conclusions: List<Conclusion>,
    /** The stored transactions that are as they were, so no conclusion was made of their records again. */
    val untouched: Set<Long> = emptySet(),
    val loaded: LoadedRecords? = null,
) {
    /** Those that become transactions. */
    val counted: List<Conclusion> = conclusions.filter { it.setAside == null }
}

/**
 * Every event worked out from the records, without writing anything. Only a person sets a record aside for good. With what
 * they were matched as before, only what has changed since is matched again, where it can reach few enough. A [narrow] change
 * brings no source: only what it may have changed is then read again, and worked out.
 */
internal suspend fun LedgerDatabase.workOut(
    baseline: Baseline? = null,
    narrow: Boolean = false,
): WorkedOut {
    val loaded = step("Reading the records") { loadRecords(baseline?.loaded?.takeIf { narrow }) }
    val records = loaded.records
    val context = currentCoroutineContext()
    val matching = "Matching ${records.size} records"
    val matched =
        step(matching) {
            val onPhase = { phase: String -> context.saying("$matching · $phase") }
            baseline?.let { matchReached(it, records, onPhase = onPhase, checkCancellation = context::ensureActive) }
                ?: matchAll(records, onPhase = onPhase, checkCancellation = context::ensureActive)
        }
    val feeAccounts = loaded.evidence.feeAccounts
    val untouched =
        if (narrow && baseline?.loaded?.evidence?.feeAccounts == feeAccounts) untouched(baseline, matched) else emptyMap()
    if (NarrowWork.comparedWithWhole) requireAsStored(matched, untouched, feeAccounts)
    val changedGroups = matched.groups.filterNot { group -> group.mapTo(mutableSetOf()) { it.id } in untouched.keys }
    val conclusions =
        changedGroups.mapIndexed { index, group ->
            stepOf("Working out transactions", index, changedGroups.size)
            conclude(group, feeAccounts)
        }
    return WorkedOut(records, matched, conclusions, untouched.values.toSet(), loaded)
}

/** For tests: what is taken to be as it is stored is what working it out again would give. */
private suspend fun LedgerDatabase.requireAsStored(
    matched: Matched,
    untouched: Map<Set<Long>, Long>,
    feeAccounts: Map<Long, FeeAccount>,
) {
    for (group in matched.groups) {
        val ids = group.mapTo(mutableSetOf()) { it.id }
        val transaction = untouched[ids] ?: continue
        check(unchanged(transaction, ids, conclude(group, feeAccounts))) { "Transaction $transaction is not as it was" }
    }
}

/**
 * The groups that are a stored transaction of the very records it was made of, so that working it out again would give what is
 * stored. Those that may say that two accounts keep matching are worked out all the same, as that is asked of their legs.
 */
private suspend fun LedgerDatabase.untouched(
    before: Baseline,
    matched: Matched,
): Map<Set<Long>, Long> {
    val old = before.records.associateBy { it.id }
    val stored = this.matchedRecordSets()
    val merges = activeMerges()
    return matched.groups
        .mapNotNull { group ->
            val ids = group.mapTo(mutableSetOf()) { it.id }
            val transaction = stored[ids] ?: return@mapNotNull null
            (ids to transaction).takeIf { group.all { record -> old[record.id] === record } && !mayKeepMatching(group, merges) }
        }.toMap()
}

private suspend fun LedgerDatabase.write(
    time: ChangeStamp,
    files: List<FileBatch>,
    identities: Map<FileBatch, ReadingIdentity>,
    downloads: List<DownloadBatch>,
    downloadIdentities: Map<SourceKey, String>,
) {
    val reads = read.ledgerQueries
    val writes = write.ledgerQueries
    val change = newChange(time)
    val readingAccounts = mutableMapOf<Long, Long>()
    val existing = this.matchedRecordSets()
    val changedTransactions = mutableSetOf<Long>()
    val oldEntities = mutableListOf<Long>()
    for ([fileIndex, file] in files.withIndex()) {
        stepOf("Storing files", fileIndex, files.size)
        val identity = identities.getValue(file)
        val previousSource = read.filesQueries.fileByChecksum(file.batch.source.value).awaitAsOneOrNull()
        val source: Long
        val action: SourceAction
        val records: List<Record>
        val coordinatesValid: Boolean
        if (previousSource == null) {
            writes.insertSource(file.batch.producedAt.toString())
            source = reads.lastId().awaitAsOne()
            action = SourceAction.ADDED
            writes.insertFile(source, file.fileName, file.batch.source.value)
            write.filesQueries.insertBlob(source, file.original)
            this.saveComparison(source, file.batch.comparison)
            coordinatesValid = false
            records = recognise(file)
        } else {
            source = previousSource
            rememberFilePath(source, file.fileName)
            // One that was only kept is added now.
            val wasRead = read.filesQueries.readingIdentity(source).awaitAsOneOrNull() != null
            action =
                when {
                    read.sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne() -> SourceAction.RESTORED
                    wasRead -> SourceAction.READ_AGAIN
                    else -> SourceAction.ADDED
                }
            if (wasRead) this.requireSameComparison(source, file.batch.comparison) else this.saveComparison(source, file.batch.comparison)
            val stored = this.storedRecords(source, file.batch.source)
            val storedIds = stored.map { it.id }.toSet()
            for ([ids, transaction] in existing) {
                if (ids.any { it in storedIds }) {
                    this.preserveTransactionVersion(transaction, change)
                    changedTransactions.add(transaction)
                }
            }
            coordinatesValid = read.filesQueries
                .readingIdentity(source)
                .awaitAsOneOrNull()
                ?.layout == identity.layout
            records = this.prepareReplacement(stored, recognise(file), coordinatesValid, change)
            writes.updateSourceTime(file.batch.producedAt.toString(), source)
            write.sourceLifecycleQueries.restoreSource(source)
            write.filesQueries.clearRowErrors(source)
            write.entitiesQueries.clearSourceInstitution(source)
            write.assetsQueries.clearCatalog(source)
            oldEntities.addAll(read.entitiesQueries.sourceEntityRecords(source).awaitAsList())
            if (!coordinatesValid) write.filesQueries.clearSheets(source)
        }
        write.filesQueries.saveReadingIdentity(source, identity.layout, identity.content)
        if (file.batch.catalogue) write.assetsQueries.insertCatalog(source)
        file.catalogueName?.let { write.cataloguesQueries.saveCatalogueDocument(source, it) }
        val rowsBySheet = file.rows.entries.groupBy { it.key.sheet }
        if (!coordinatesValid) {
            for (sheet in rowsBySheet.keys + file.sheets.keys) {
                val content = file.sheets[sheet]
                write.filesQueries.insertSheet(source, sheet.toLong(), content?.name ?: file.fileName)
                val columns = content?.columns ?: List(rowsBySheet[sheet].orEmpty().maxOfOrNull { it.value.size } ?: 0) { "" }
                columns.forEachIndexed { index, name -> write.filesQueries.insertColumn(source, sheet.toLong(), index.toLong(), name) }
            }
        }
        linkChange(change, source, action)
        file.batch.reading.institution
            ?.let { write.entitiesQueries.setSourceInstitution(source, it) }
        write.entitiesQueries.setSourceStrategy(source, file.batch.reading.strategy)
        val storedStrategy = read.strategiesQueries.strategyByName(file.batch.reading.strategy).awaitAsOneOrNull()
        storedStrategy?.let { strategy ->
            write.strategiesQueries.recordReading(change, source, strategy.id)
            file.batch.reading.institution
                ?.let { write.strategiesQueries.recordReadingInstitution(change, source, it) }
            file.batch.matchingWindow?.let { write.strategiesQueries.recordReadingWindow(change, source, it.businessDays.toLong()) }
        }
        if (!coordinatesValid) {
            for ([row, cells] in file.rows) {
                writes.insertRow(source, row.sheet.toLong(), row.row.toLong())
                cells.forEachIndexed { column, value ->
                    if (value.isNotEmpty()) writes.insertCell(source, row.sheet.toLong(), row.row.toLong(), column.toLong(), value)
                }
            }
            for ([row, origins] in file.databaseRows) {
                for (origin in origins) {
                    write.filesQueries.rememberDatabaseRow(source, row.sheet.toLong(), row.row.toLong(), origin.table, origin.key)
                }
            }
            file.pdf?.let { pdf -> this.storePdf(source, change, rowsBySheet.keys + file.sheets.keys, pdf) }
        }
        for (unread in file.batch.unread) {
            write.filesQueries.recordRowError(source, unread.row.sheet.toLong(), unread.row.row.toLong(), unread.reason)
        }
        val writer = ReportedEntityWriter(this, source)
        // A comparison keeps its own names for accounts and people, so it names none of ours.
        val comparison = read.reconciliationQueries.comparisonOfSource(source).awaitAsOneOrNull()
        val readingAccount =
            file.batch.reading.account
                ?.takeIf { comparison == null }
                ?.let { writer.storeAccount(it) }
        if (readingAccount != null) readingAccounts[source] = readingAccount
        storeEntities(file.batch.entities, writer, comparison != null)
        write.ordersQueries.clearSourceOrders(source)
        for (order in file.batch.orders) storeOrder(source, order, writer)
        for (record in records) storeRecord(source, record, writer, file.batch.reading.holder, comparison)
    }
    val altered = Altered(existing, changedTransactions, oldEntities)
    for ([index, download] in downloads.withIndex()) {
        stepOf("Storing downloads", index, downloads.size)
        storeDownload(change, download, downloadIdentities.getValue(download.batch.source), altered)
    }
    write.ordersQueries.removeEmptyOrders()

    step("Recognising accounts and assets") {
        this.refreshAccountRecognition(change)
        this.refreshAssetRecognition(change)
        if (oldEntities.isNotEmpty()) {
            for (entity in oldEntities) write.entitiesQueries.removeEntityRecord(entity)
            this.refreshAccountRecognition(change)
            this.refreshAssetRecognition(change)
        }
    }
    for ([source, record] in readingAccounts) {
        read.entitiesQueries
            .recordEntity(record)
            .awaitAsOneOrNull()
            ?.let { write.strategiesQueries.recordReadingAccount(change, source, it) }
    }
    val worked = this.concludeAll()
    step("Saving transactions") { replaceConclusions(worked.counted, change, existing, changedTransactions) }
    step("Tidying up") {
        this.cleanupUnusedAccountPeople(change)
        this.cleanupUnusedAssets()
    }
    step("Keeping history") { this.keepFactHistory(change) }
    step("Finding suggestions") { this.keepSuggestions(worked) }
    requestChange()?.waiting = false
}

internal suspend fun LedgerDatabase.storeRecord(
    source: Long,
    record: Record,
    writer: ReportedEntityWriter,
    holder: String?,
    comparison: Long?,
    responses: Map<Int, Long>? = null,
    items: Map<SourceRow, Place.JsonPath> = emptyMap(),
) {
    val reads = read.ledgerQueries
    val writes = write.ledgerQueries
    val attributesReads = read.attributesQueries
    val attributesWrites = write.attributesQueries
    val evidence = write.matchingEvidenceQueries
    val id =
        if (record.id == 0L) {
            writes.insertRecord(source, record.date, record.description)
            reads.lastId().awaitAsOne()
        } else {
            writes.updateRecord(record.date, record.description, record.id)
            record.id
        }
    for ([name, value] in record.attributes) {
        attributesWrites.insertAttributeName(name)
        attributesWrites.saveRecordAttribute(id, attributesReads.attributeNameId(name).awaitAsOne(), value)
    }
    record.window?.let { evidence.saveWindow(id, it.toLong()) }
    record.instant?.let { evidence.saveInstant(id, it.toString()) }
    writes.clearVoidRecord(id)
    record.voidReason?.let { writes.saveVoidRecord(id, it) }
    for (identifier in record.identifiers) {
        evidence.insertIdentifierType(identifier.type)
        evidence.saveIdentifier(id, identifier.value, identifier.type)
    }
    this.write.reconciliationQueries.clearRecordGaps(id)
    for (gap in record.gaps) this.write.reconciliationQueries.insertGap(id, gap.name.trim(), gap.kind.name)
    write.categoriesQueries.clearRecordRefunds(id)
    for (refund in record.refundOf) {
        evidence.insertIdentifierType(refund.type)
        write.categoriesQueries.saveRefundIdentifierByName(id, refund.value, refund.type)
    }
    write.reconciliationQueries.clearAllBalances(id)
    if (record.allBalances) write.reconciliationQueries.saveAllBalances(id)
    writes.clearPayPeriod(id)
    record.payPeriod?.let { writes.savePayPeriod(id, it.firstDate.toString(), it.lastDate.toString(), it.yearStart.toString()) }
    write.ordersQueries.clearRecordOrder(id)
    record.fillOf?.let { write.ordersQueries.saveOrderFill(id, this.orderId(it)) }
    val lineIds = mutableListOf<Long>()
    (record.lines + record.stated).forEachIndexed { position, line ->
        // A comparison source is the statement of no account of ours, so all it says is claimed.
        val standing =
            when (line.standing) {
                is Standing.Stated -> "STATED"
                Standing.Own -> if (comparison == null) "OWN" else "CLAIMED"
                Standing.Claimed -> "CLAIMED"
            }
        val [account, asset, amount] = line.movement
        val lineId =
            if (line.id == 0L) {
                writes.insertLine(id, source, position.toLong(), standing, account, asset, amount.toString())
                reads.lastId().awaitAsOne()
            } else {
                writes.updateLine(position.toLong(), standing, account, asset, amount.toString(), line.id)
                line.id
            }
        lineIds += lineId
        write.assetsQueries.saveLineAssetRecord(lineId, writer.storeAsset(checkNotNull(line.reportedAsset)))
        writes.clearLineExchanged(lineId)
        write.attributesQueries.clearSubLines(lineId)
        line.subLines.forEachIndexed { index, sub ->
            write.attributesQueries.saveSubLine(lineId, index.toLong(), sub.description, sub.amount.toLedgerUnits())
            write.attributesQueries.saveSubLineFigures(reads.lastId().awaitAsOne(), sub.figures)
        }
        if (line.exchanged) writes.markLineExchanged(lineId)
        write.attributesQueries.clearLineFigure(lineId)
        write.attributesQueries.saveLineFigures(lineId, line.figures)
        this.storeStatedFigure(lineId, line.standing, record.moment)
        if (responses == null) {
            for (row in line.rows) writes.linkRow(lineId, source, row.sheet.toLong(), row.row.toLong())
        } else {
            for (path in line.places(items)) {
                write.downloadsQueries
                    .linkJsonPath(lineId, source, responses.getValue(path.response), path.path)
            }
        }
        for (cell in line.cells.distinct()) {
            writes
                .linkCell(lineId, source, cell.sheet.toLong(), cell.row.toLong(), cell.column.toLong())
        }
        if (comparison != null) {
            val name = line.reportedAccount?.displayNameOrNull()
            if (name == null) {
                write.reconciliationQueries.clearComparisonLine(lineId)
            } else {
                write.reconciliationQueries.addComparisonAccount(comparison, name)
                write.reconciliationQueries
                    .linkComparisonLine(lineId, read.reconciliationQueries.comparisonAccountId(comparison, name).awaitAsOne())
            }
            return@forEachIndexed
        }
        line.reportedAccount?.let { reported ->
            val account =
                if (line.standing == Standing.Own && holder != null && reported.owners.isEmpty()) {
                    reported.copy(owners = listOf(Fact(PersonRecord(listOf(Fact(holder))))))
                } else {
                    reported
                }
            writer.storeAccount(account)?.let { write.entitiesQueries.saveLineAccountRecord(lineId, it) }
        }
    }
    for ([position, line] in record.lines.withIndex()) {
        writes.clearLineFee(lineIds[position])
        line.feeOf?.let { writes.saveLineFee(lineIds[position], lineIds[it]) }
    }
}

/** Keeps what kind of figure a stated line is, and when it holds. */
internal suspend fun LedgerDatabase.storeStatedFigure(
    line: Long,
    standing: Standing,
    moment: Instant,
) {
    val queries = write.reconciliationQueries
    queries.clearStatedBalance(line)
    queries.clearStatedWorth(line)
    queries.clearStatedTotal(line)
    val figure = (standing as? Standing.Stated)?.figure ?: return
    when (figure) {
        is StatedFigure.Balance -> {
            queries.saveStatedBalance(line, (figure.at ?: moment).epochSeconds)
        }

        is StatedFigure.Worth -> {
            queries.saveStatedWorth(line, (figure.at ?: moment).epochSeconds)
        }

        is StatedFigure.Total -> {
            queries.saveStatedTotal(
                line,
                figure.figure.subject.trim(),
                figure.figure.figure.trim(),
                figure.from.epochSeconds,
                figure.to.epochSeconds,
            )
        }
    }
}

private suspend fun LedgerDatabase.storePdf(
    source: Long,
    change: Long,
    sheets: Set<Int>,
    pdf: PdfContent,
) {
    val files = write.filesQueries
    files.insertPdfReading(source, change)
    val reading = read.ledgerQueries.lastId().awaitAsOne()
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

private suspend fun LedgerDatabase.orderId(number: OrderNumber): Long {
    this.write.matchingEvidenceQueries.insertIdentifierType(number.type)
    this.write.ordersQueries.insertOrderByNumber(number.value, number.type)
    return this.read.ordersQueries
        .orderByNumber(number.type, number.value)
        .awaitAsOne()
}

/** What one source says about an order. The order itself is its number, so there is nothing to match. */
internal suspend fun LedgerDatabase.storeOrder(
    source: Long,
    order: OrderRecord,
    writer: ReportedEntityWriter,
    responses: Map<Int, Long> = emptyMap(),
) {
    val orders = write.ordersQueries
    val account = requireNotNull(writer.storeAccount(order.account)) { "An order needs an account" }
    orders.insertOrderRecord(
        source,
        this.orderId(order.number),
        account,
        order.placedAt.toEpochMilliseconds(),
        order.side.name,
        writer.storeAsset(order.asset),
        writer.storeAsset(order.against),
        order.state.name,
    )
    val id =
        this.read.ledgerQueries
            .lastId()
            .awaitAsOne()
    order.quantity?.let { orders.insertQuantity(id, it.measuredIn.name, it.amount.toLedgerUnits()) }
    order.limit?.let { orders.insertLimit(id, it.toLedgerUnits()) }
    for ([name, value] in order.attributes) {
        this.write.attributesQueries.insertAttributeName(name)
        orders.insertOrderAttribute(
            id,
            this.read.attributesQueries
                .attributeNameId(name)
                .awaitAsOne(),
            value,
        )
    }
    for (path in order.places.filterIsInstance<Place.JsonPath>().distinct()) {
        orders.linkOrderJson(id, responses.getValue(path.response), path.path)
    }
    for (cell in order.places.filterIsInstance<Place.Cell>().distinct()) {
        orders.linkOrderCell(id, source, cell.sheet.toLong(), cell.row.toLong(), cell.column.toLong())
    }
}

private suspend fun LedgerDatabase.saveComparison(
    source: Long,
    comparison: String?,
) {
    val name = comparison?.trim() ?: return
    write.reconciliationQueries.insertComparison(name)
    write.reconciliationQueries.linkComparisonSource(source, read.reconciliationQueries.comparisonId(name).awaitAsOne())
}

private suspend fun LedgerDatabase.requireSameComparison(
    source: Long,
    comparison: String?,
) {
    val stored =
        this.read.reconciliationQueries.comparisonOfSource(source).awaitAsOneOrNull()?.let { id ->
            read.reconciliationQueries
                .allComparisons()
                .awaitAsList()
                .single { it.id == id }
                .name
        }
    require(stored == comparison?.trim()) { "A file is a comparison source or one of ours, not both" }
}

internal suspend fun storeEntities(
    entities: List<EntityRecord>,
    writer: ReportedEntityWriter,
    comparison: Boolean,
) {
    for (entity in entities) {
        when (entity) {
            is AccountRecord -> if (!comparison) writer.storeAccount(entity)
            is PersonRecord -> if (!comparison) writer.storePerson(entity)
            is AssetRecord -> writer.storeAsset(entity)
        }
    }
}
