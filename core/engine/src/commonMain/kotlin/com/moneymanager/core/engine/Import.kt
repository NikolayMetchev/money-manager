package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.accountLocationsInForce
import com.moneymanager.core.db.preserveTransactionVersion
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.survivorOf
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.EntityRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.OrderNumber
import com.moneymanager.core.model.OrderRecord
import com.moneymanager.core.model.PersonRecord
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.StatedFigure
import com.moneymanager.core.model.TransactionIdentifier
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Reads the request's files, skipping any already read the same way. */
internal suspend fun MoneyManagerDatabase.applyImport(
    files: List<FileBatch>,
    time: ChangeStamp,
    identities: Map<FileBatch, ReadingIdentity>,
    downloads: List<DownloadBatch> = emptyList(),
    downloadIdentities: Map<SourceKey, String> = emptyMap(),
) {
    val newFiles =
        files.filter { file ->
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
    val newDownloads =
        downloads.filter { download ->
            val source = downloadsQueries.downloadByKey(download.batch.source.value).awaitAsOneOrNull() ?: return@filter true
            downloadsQueries.downloadReading(source).awaitAsOneOrNull() != downloadIdentities.getValue(download.batch.source) ||
                sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()
        }
    if (newFiles.isNotEmpty() || newDownloads.isNotEmpty()) {
        this.write(time, newFiles, identities, newDownloads, downloadIdentities)
    }
}

private data class MatchingCalendar(
    val zone: TimeZone,
    val holidays: Set<LocalDate>,
    val weekend: Int,
)

internal suspend fun MoneyManagerDatabase.recordsForMatching(): List<Record> {
    val identifiers = matchingEvidenceQueries.allIdentifiers().awaitAsList().groupBy { it.record_id }
    val orders = ordersQueries.recordOrders().awaitAsList().associate { it.record_id to OrderNumber(it.name, it.number) }
    val decisions = this.decisionsInForce()
    val rowPlaces = ledgerQueries.matchingLineRows().awaitAsList().groupBy { it.line_id }
    val exchanged = ledgerQueries.exchangedLines().awaitAsList().toSet()
    val itemising = ledgerQueries.onlyItemisingRecords().awaitAsList().toSet()
    val namingOwner = ledgerQueries.linesNamingOwner().awaitAsList().toSet()
    val institutions = ledgerQueries.sourceInstitutions().awaitAsList().associate { it.checksum to it.institution }
    val strategies = ledgerQueries.sourceStrategies().awaitAsList().associate { it.checksum to it.strategy }
    val through = entitiesQueries.allLineThrough().awaitAsList().groupBy({ it.record_line_id }, { Via(it.account_id, it.name) })
    val subLines =
        attributesQueries
            .allSubLines()
            .awaitAsList()
            .groupBy({ it.record_line_id }, { SubLine(it.description, fromLedgerUnits(it.amount)) })
    val ranges = attributesQueries.eventTimeRanges().awaitAsList().groupBy({ it.record_id }, { it.name to it.time_bound })
    val calendars = mutableMapOf<Long, MatchingCalendar>()
    val locations = accountLocationsInForce()
    val merges = activeMerges()
    val default = settingsQueries.defaultLocation().awaitAsOneOrNull()
    val voids = ledgerQueries.voidRecords().awaitAsList().associate { it.record_id to it.reason }
    val adoptions = this.adoptions()
    val accountNames = entitiesQueries.entitiesOfKind("ACCOUNT").awaitAsList().associate { it.id to it.name }
    val assetSymbols = mutableMapOf<Long, String>()
    val fees = ledgerQueries.feeLines().awaitAsList().associate { it.record_line_id to it.charged_line_id }
    val feeAccounts = this.feeAccounts()
    return ledgerQueries.recordsForMatching(WORKED_OUT_SET_ASIDE, adoptions.records).awaitAsList().groupBy { it.id }.map { [id, lines] ->
        val first = lines.first()
        val own = lines.firstOrNull { it.standing == "OWN" }
        val ownAccount = own?.let { decisions.accounts[it.line_id]?.value ?: it.account_id }
        val calendarId = ownAccount?.let { locations[survivorOf(it, merges)] } ?: default
        val calendar =
            calendarId?.let { calendar ->
                calendars.getOrPut(calendar) {
                    val info = settingsQueries.calendarById(calendar).awaitAsOne()
                    MatchingCalendar(
                        TimeZoneContext.System.get(info.time_zone),
                        settingsQueries
                            .calendarHolidays(calendar)
                            .awaitAsList()
                            .map(LocalDate::parse)
                            .toSet(),
                        weekendOf(settingsQueries.calendarWeekend(calendar).awaitAsList().map { it.toInt() }),
                    )
                }
            }
        val instant = first.instant?.let(Instant::parse)
        // A record is chosen as a whole, so its choice holds for every line.
        val chosen =
            lines.flatMap { decisions.chosen[it.line_id].orEmpty().entries }.groupBy({ it.key }, { it.value }).mapValues { [_, ids] ->
                ids.max()
            }
        Record(
            SourceKey(first.checksum),
            if (instant != null && calendar != null) instant.toLocalDateTime(calendar.zone).date.toString() else first.event_date,
            first.description,
            lines
                .map {
                    val adopted = it.line_id.takeIf { id in adoptions.records }?.let { line -> adoptions.accounts[line] }
                    val account = if (id in adoptions.records) adopted?.let(accountNames::get) ?: UNIDENTIFIED else it.account
                    val correctedAccount =
                        decisions.accounts[it.line_id]?.let { said ->
                            Decided(Named(said.value, accountNames.getValue(said.value)), said.decision)
                        }
                    val correctedAsset =
                        decisions.assets[it.line_id]?.let { said ->
                            val symbol = assetSymbols.getOrPut(said.value) { assetsQueries.assetSymbol(said.value).awaitAsOne() }
                            Decided(Named(said.value, symbol), said.decision)
                        }
                    Line(
                        if (it.standing == "OWN") Standing.Own else Standing.Claimed,
                        Movement(
                            account,
                            it.asset,
                            BigDecimal(it.amount),
                            accountId = if (id in adoptions.records) adopted else it.account_id,
                            assetId = it.asset_id,
                        ),
                        rows =
                            rowPlaces[it.line_id]
                                .orEmpty()
                                .map { place -> SourceRow(place.sheet.toInt(), place.row_number.toInt()) }
                                .toSet(),
                        id = it.line_id,
                        exchanged = it.line_id in exchanged,
                        decidedExchange = it.line_id in decisions.exchanged,
                        namesOwner = it.line_id in namingOwner && correctedAccount == null,
                        subLines = subLines[it.line_id].orEmpty(),
                        through = through[it.line_id].orEmpty(),
                        correction = decisions.amounts[it.line_id],
                        accountCorrection = correctedAccount,
                        assetCorrection = correctedAsset,
                        chosen = chosen,
                    )
                }.chargingFees(fees, feeAccounts),
            id = id,
            identifiers = identifiers[id].orEmpty().map { TransactionIdentifier(it.name, it.identifier_value) }.toSet(),
            window = first.business_days?.toInt(),
            instant = instant,
            attributes = ranges[id].orEmpty().toMap(),
            producedAt = Instant.parse(first.produced_at),
            voidReason = voids[id],
            onlyItemises = id in itemising,
            fillOf = orders[id],
            holidays = calendar?.holidays.orEmpty(),
            weekend = calendar?.weekend ?: SATURDAY_SUNDAY,
            institution = institutions[first.checksum],
            strategy = strategies[first.checksum],
            decided =
                decisions.records[id]
                    ?: adoptions.carried[id].orEmpty().firstNotNullOfOrNull { decisions.records[it] }
                    ?: RecordDecisions(),
        )
    }
}

/** Works out every transaction again. Events whose records disagree are set aside instead. */
internal suspend fun MoneyManagerDatabase.concludeAll(): WorkedOut {
    ledgerQueries.clearWorkedOutSetAside(WORKED_OUT_SET_ASIDE)
    val worked = workOut()
    for (conclusion in worked.conclusions) {
        conclusion.setAside?.let { reason ->
            val event = conclusion.records.minOf { it.id }
            conclusion.records.forEach { ledgerQueries.setAside(it.id, reason, event) }
        }
    }
    checkTransactions(worked.counted)
    return worked
}

/** What matching makes of the records: its suggestions too, so one pass gives both. */
internal class WorkedOut(
    val matched: Matched,
    val conclusions: List<Conclusion>,
) {
    /** Those that become transactions. */
    val counted: List<Conclusion> = conclusions.filter { it.setAside == null }
}

/** Every event worked out from the records, without writing anything. Only a person sets a record aside for good. */
internal suspend fun MoneyManagerDatabase.workOut(): WorkedOut {
    val feeAccounts = this.feeAccounts()
    val matched = matchAll(recordsForMatching())
    return WorkedOut(matched, matched.groups.map { conclude(it, feeAccounts) })
}

private suspend fun MoneyManagerDatabase.write(
    time: ChangeStamp,
    files: List<FileBatch>,
    identities: Map<FileBatch, ReadingIdentity>,
    downloads: List<DownloadBatch>,
    downloadIdentities: Map<SourceKey, String>,
) {
    val queries = ledgerQueries
    val change = newChange(time)
    val readingAccounts = mutableMapOf<Long, Long>()
    val existing = this.matchedRecordSets()
    val changedTransactions = mutableSetOf<Long>()
    val oldEntities = mutableListOf<Long>()
    for (file in files) {
        val identity = identities.getValue(file)
        val previousSource = filesQueries.fileByChecksum(file.batch.source.value).awaitAsOneOrNull()
        val source: Long
        val action: SourceAction
        val records: List<Record>
        val coordinatesValid: Boolean
        if (previousSource == null) {
            queries.insertSource(file.batch.producedAt.toString())
            source = queries.lastId().awaitAsOne()
            action = SourceAction.ADDED
            queries.insertFile(source, file.fileName, file.batch.source.value)
            filesQueries.insertBlob(source, file.original)
            this.saveComparison(source, file.batch.comparison)
            coordinatesValid = false
            records = recognise(file)
        } else {
            source = previousSource
            // One that was only kept is added now.
            val wasRead = filesQueries.readingIdentity(source).awaitAsOneOrNull() != null
            action =
                when {
                    sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne() -> SourceAction.RESTORED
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
            coordinatesValid = filesQueries.readingIdentity(source).awaitAsOneOrNull()?.layout == identity.layout
            records = this.prepareReplacement(stored, recognise(file), coordinatesValid, change)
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
        file.catalogueName?.let { cataloguesQueries.saveCatalogueDocument(source, it) }
        val rowsBySheet = file.rows.entries.groupBy { it.key.sheet }
        if (!coordinatesValid) {
            for (sheet in rowsBySheet.keys + file.sheets.keys) {
                val content = file.sheets[sheet]
                filesQueries.insertSheet(source, sheet.toLong(), content?.name ?: file.fileName)
                val columns = content?.columns ?: List(rowsBySheet[sheet].orEmpty().maxOfOrNull { it.value.size } ?: 0) { "" }
                columns.forEachIndexed { index, name -> filesQueries.insertColumn(source, sheet.toLong(), index.toLong(), name) }
            }
        }
        linkChange(change, source, action)
        file.batch.reading.institution
            ?.let { entitiesQueries.setSourceInstitution(source, it) }
        entitiesQueries.setSourceStrategy(source, file.batch.reading.strategy)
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
        // A comparison keeps its own names for accounts and people, so it names none of ours.
        val comparison = reconciliationQueries.comparisonOfSource(source).awaitAsOneOrNull()
        val readingAccount =
            file.batch.reading.account
                ?.takeIf { comparison == null }
                ?.let { writer.storeAccount(it) }
        if (readingAccount != null) readingAccounts[source] = readingAccount
        storeEntities(file.batch.entities, writer, comparison != null)
        ordersQueries.clearSourceOrders(source)
        for (order in file.batch.orders) storeOrder(source, order, writer)
        for (record in records) storeRecord(source, record, writer, file.batch.reading.holder, comparison)
    }
    val altered = Altered(existing, changedTransactions, oldEntities)
    for (download in downloads) storeDownload(change, download, downloadIdentities.getValue(download.batch.source), altered)
    ordersQueries.removeEmptyOrders()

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
    val worked = this.concludeAll()
    replaceConclusions(worked.counted, change, existing, changedTransactions)
    this.cleanupUnusedAccountPeople(change)
    this.cleanupUnusedAssets()
    this.keepSuggestions(worked)
    queries.renewMark()
    requestChange()?.waiting = false
}

internal suspend fun MoneyManagerDatabase.storeRecord(
    source: Long,
    record: Record,
    writer: ReportedEntityWriter,
    holder: String?,
    comparison: Long?,
    responses: Map<Int, Long>? = null,
    items: Map<SourceRow, Place.JsonPath> = emptyMap(),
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
    queries.clearVoidRecord(id)
    record.voidReason?.let { queries.saveVoidRecord(id, it) }
    for (identifier in record.identifiers) {
        evidence.insertIdentifierType(identifier.type)
        evidence.saveIdentifier(id, identifier.value, identifier.type)
    }
    this.reconciliationQueries.clearRecordGaps(id)
    for (gap in record.gaps) this.reconciliationQueries.insertGap(id, gap.name.trim(), gap.kind.name)
    categoriesQueries.clearRecordRefunds(id)
    for (refund in record.refundOf) {
        evidence.insertIdentifierType(refund.type)
        categoriesQueries.saveRefundIdentifierByName(id, refund.value, refund.type)
    }
    reconciliationQueries.clearAllBalances(id)
    if (record.allBalances) reconciliationQueries.saveAllBalances(id)
    queries.clearPayPeriod(id)
    record.payPeriod?.let { queries.savePayPeriod(id, it.firstDate.toString(), it.lastDate.toString(), it.yearStart.toString()) }
    ordersQueries.clearRecordOrder(id)
    record.fillOf?.let { ordersQueries.saveOrderFill(id, this.orderId(it)) }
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
                queries.insertLine(id, source, position.toLong(), standing, account, asset, amount.toString())
                queries.lastId().awaitAsOne()
            } else {
                queries.updateLine(position.toLong(), standing, account, asset, amount.toString(), line.id)
                line.id
            }
        lineIds += lineId
        assetsQueries.saveLineAssetRecord(lineId, writer.storeAsset(checkNotNull(line.reportedAsset)))
        queries.clearLineExchanged(lineId)
        attributesQueries.clearSubLines(lineId)
        line.subLines.forEachIndexed { index, sub ->
            attributesQueries.saveSubLine(lineId, index.toLong(), sub.description, sub.amount.toLedgerUnits())
            sub.figure?.let { attributesQueries.saveSubLineFigure(queries.lastId().awaitAsOne(), it.subject.trim(), it.figure.trim()) }
        }
        if (line.exchanged) queries.markLineExchanged(lineId)
        attributesQueries.clearLineFigure(lineId)
        line.figure?.let { attributesQueries.saveLineFigure(lineId, it.subject.trim(), it.figure.trim()) }
        this.storeStatedFigure(lineId, line.standing, record.moment)
        if (responses == null) {
            for (row in line.rows) queries.linkRow(lineId, source, row.sheet.toLong(), row.row.toLong())
        } else {
            for (path in line.places(items)) downloadsQueries.linkJsonPath(lineId, source, responses.getValue(path.response), path.path)
        }
        for (cell in line.cells.distinct()) {
            queries
                .linkCell(lineId, source, cell.sheet.toLong(), cell.row.toLong(), cell.column.toLong())
        }
        if (comparison != null) {
            val name = line.reportedAccount?.let { runCatching { it.displayName() }.getOrNull() }
            if (name == null) {
                reconciliationQueries.clearComparisonLine(lineId)
            } else {
                reconciliationQueries.addComparisonAccount(comparison, name)
                reconciliationQueries.linkComparisonLine(lineId, reconciliationQueries.comparisonAccountId(comparison, name).awaitAsOne())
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
            writer.storeAccount(account)?.let { entitiesQueries.saveLineAccountRecord(lineId, it) }
        }
    }
    for ([position, line] in record.lines.withIndex()) {
        queries.clearLineFee(lineIds[position])
        line.feeOf?.let { queries.saveLineFee(lineIds[position], lineIds[it]) }
    }
}

/** Keeps what kind of figure a stated line is, and when it holds. */
internal suspend fun MoneyManagerDatabase.storeStatedFigure(
    line: Long,
    standing: Standing,
    moment: Instant,
) {
    val queries = reconciliationQueries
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

private suspend fun MoneyManagerDatabase.orderId(number: OrderNumber): Long {
    this.matchingEvidenceQueries.insertIdentifierType(number.type)
    this.ordersQueries.insertOrderByNumber(number.value, number.type)
    return this.ordersQueries.orderByNumber(number.type, number.value).awaitAsOne()
}

/** What one source says about an order. The order itself is its number, so there is nothing to match. */
internal suspend fun MoneyManagerDatabase.storeOrder(
    source: Long,
    order: OrderRecord,
    writer: ReportedEntityWriter,
    responses: Map<Int, Long> = emptyMap(),
) {
    val orders = this.ordersQueries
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
    val id = this.ledgerQueries.lastId().awaitAsOne()
    order.quantity?.let { orders.insertQuantity(id, it.measuredIn.name, it.amount.toLedgerUnits()) }
    order.limit?.let { orders.insertLimit(id, it.toLedgerUnits()) }
    for ([name, value] in order.attributes) {
        this.attributesQueries.insertAttributeName(name)
        orders.insertOrderAttribute(id, this.attributesQueries.attributeNameId(name).awaitAsOne(), value)
    }
    for (path in order.places.filterIsInstance<Place.JsonPath>().distinct()) {
        orders.linkOrderJson(id, responses.getValue(path.response), path.path)
    }
    for (cell in order.places.filterIsInstance<Place.Cell>().distinct()) {
        orders.linkOrderCell(id, source, cell.sheet.toLong(), cell.row.toLong(), cell.column.toLong())
    }
}

private suspend fun MoneyManagerDatabase.saveComparison(
    source: Long,
    comparison: String?,
) {
    val name = comparison?.trim() ?: return
    reconciliationQueries.insertComparison(name)
    reconciliationQueries.linkComparisonSource(source, reconciliationQueries.comparisonId(name).awaitAsOne())
}

private suspend fun MoneyManagerDatabase.requireSameComparison(
    source: Long,
    comparison: String?,
) {
    val stored =
        this.reconciliationQueries.comparisonOfSource(source).awaitAsOneOrNull()?.let { id ->
            reconciliationQueries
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

/** A fee goes to the fee account of the account its charged line is about, as that account is now. */
private fun List<Line>.chargingFees(
    fees: Map<Long, Long>,
    feeAccounts: Map<Long, FeeAccount>,
): List<Line> =
    map { line ->
        val charged = fees[line.id]?.let { id -> indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: return@map line
        val chargedTo = this[charged].decidedVariants.single()
        val fee = feeAccounts.feesOf(chargedTo)
        line.copy(
            movement = line.movement.copy(account = fee.name, accountId = fee.accountId),
            feeOf = charged,
        )
    }
