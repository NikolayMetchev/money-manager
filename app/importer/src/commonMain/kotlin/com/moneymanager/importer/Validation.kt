package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.GapKind
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Outcome
import com.moneymanager.domain.model.PayPeriod
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.PdfMethod
import com.moneymanager.observationmatcher.displayCode
import com.moneymanager.observationmatcher.displayName
import com.moneymanager.observationmatcher.displayNameOrNull
import com.moneymanager.observationmatcher.requireFitsLedger

/** Checks the file transport and the transfer shapes the engine currently accepts. */
internal fun checkBatches(request: ImportRequest): List<FileBatch> {
    require(request.files.distinctBy { it.batch.source }.size == request.files.size) { "Conflicting actions for one source" }
    return request.files.onEach { file ->
        val batch = file.batch
        require(batch.source.value.isNotBlank() && file.fileName.isNotBlank()) { "Missing file identity" }
        require(file.catalogueName?.let { batch.catalogue && it.isNotBlank() } != false) { "Invalid catalogue name" }
        require(file.rows.keys.all { it.sheet >= 0 && it.row >= 0 }) { "Invalid row address" }
        require(file.sheets.keys.all { it >= 0 })
        require(file.sheets.values.all { it.name.isNotBlank() })
        require(
            file.rows.all { [row, cells] ->
                file.sheets[row.sheet]
                    ?.columns
                    ?.size
                    ?.let { cells.size <= it } != false
            },
        )
        require(file.databaseRows.keys.all { it in file.rows })
        require(
            file.databaseRows.values
                .flatten()
                .all { it.table.isNotBlank() && it.key.isNotBlank() },
        )
        file.pdf?.let { pdf ->
            require(pdf.pages.isNotEmpty())
            for (page in pdf.pages) {
                require((page.method == PdfMethod.TYPED && page.tool == null) || !page.tool.isNullOrBlank())
                require(
                    page.lines.all { line ->
                        val box = line.box
                        box == null || (page.method != PdfMethod.TYPED && box.left < box.right && box.top < box.bottom)
                    },
                )
            }
            for ([cell, address] in pdf.cellOrigins) {
                require(!file.rows[SourceRow(cell.sheet, cell.row)]?.getOrNull(cell.column).isNullOrEmpty())
                requireNotNull(
                    pdf.pages
                        .getOrNull(address.page)
                        ?.lines
                        ?.getOrNull(address.line),
                )
            }
        }
        checkBatch(batch, file.rows.keys) { place ->
            place is Place.Cell && !file.rows[SourceRow(place.sheet, place.row)]?.getOrNull(place.column).isNullOrEmpty()
        }
    }
}

internal fun checkDownloads(request: ImportRequest): List<DownloadBatch> {
    val keys = request.files.map { it.batch.source } + request.downloads.map { it.batch.source }
    require(keys.distinct().size == keys.size) { "Conflicting actions for one source" }
    return request.downloads.onEach { download ->
        require(
            download.batch.source.value
                .startsWith("download:"),
        ) { "Missing download identity" }
        require(download.batch.comparison == null && !download.batch.catalogue)
        val responses =
            download.exchanges.indices
                .filter { download.exchanges[it].json != null }
                .toSet()
        require(download.items.values.all { it.response in responses && it.path.isNotBlank() })
        checkBatch(download.batch, download.items.keys) { place ->
            place is Place.JsonPath && place.response in responses && place.path.isNotBlank()
        }
    }
}

private fun checkBatch(
    batch: ImportBatch,
    rows: Set<SourceRow>,
    validPlace: (Place) -> Boolean,
) {
    require(batch.reading.strategy.isNotBlank()) { "Missing strategy" }
    require(batch.reading.institution?.isNotBlank() != false) { "Missing institution name" }
    require(batch.reading.holder?.isNotBlank() != false) { "Missing holder name" }
    require(batch.comparison?.isNotBlank() != false) { "A comparison needs a name" }
    require(batch.comparison == null || (batch.orders.isEmpty() && !batch.catalogue)) { "A comparison source only describes events" }
    require(!batch.catalogue || batch.records.isEmpty()) { "A catalogue cannot contain movements" }
    require(batch.matchingWindow?.businessDays?.let { it >= 0 } != false) { "Invalid matching window" }
    require(batch.unread.distinctBy { it.row }.size == batch.unread.size) { "Duplicate unread row" }
    require(batch.unread.all { it.row in rows && it.reason.isNotBlank() }) { "Invalid unread row" }
    val unread = batch.unread.map { it.row }.toSet()
    val identifiers = batch.records.flatMap { it.identifiers }
    require(identifiers.all { it.type.isNotBlank() && it.value.isNotBlank() }) { "Invalid transaction identifier" }
    val named =
        batch.records.flatMap { record ->
            record.refundOf.map { it.type to it.value } + listOfNotNull(record.fillOf?.let { it.type to it.value })
        } +
            batch.orders.map { it.number.type to it.number.value }
    require(named.all { [type, value] -> type.isNotBlank() && value.isNotBlank() }) { "Invalid transaction identifier" }
    require(
        batch.records.none { record ->
            record.fillOf != null &&
                !record.lines.filter { it.standing !is Standing.Stated && it.account !is LineAccount.FeeOf }.all { it.exchanged }
        },
    ) { "Only a trade fills an order" }
    require(batch.records.all { record -> record.gaps.all { it.name.isNotBlank() } }) { "A gap needs a name" }
    require(batch.records.all { record -> record.gaps.distinctBy { it.name.trim() }.size == record.gaps.size }) {
        "A record names a gap twice"
    }
    checkOrders(batch, validPlace)

    for (record in batch.records) {
        require(record.attributes.all { [name, value] -> name.isNotBlank() && value.isNotBlank() })
        require(
            record.attributes.keys
                .map { it.lowercase() }
                .distinct()
                .size == record.attributes.size,
        )
        require((record.outcome as? Outcome.Declined)?.reason?.isBlank() != true) { "A declined record needs a reason" }
        record.payPeriod?.let(::requireOrdered)
        val assets =
            record.lines.mapIndexed { index, line ->
                when (val account = line.account) {
                    is LineAccount.Reported -> {
                        require(line.standing == Standing.Claimed || account.record.displayNameOrNull() != null) {
                            "Missing account name or unique identifier"
                        }
                    }

                    is LineAccount.FeeOf -> {
                        val charged = record.lines.getOrNull(account.line)
                        require(
                            line.standing == Standing.Claimed && account.line != index && charged != null &&
                                charged.standing !is Standing.Stated && charged.account is LineAccount.Reported,
                        ) { "A fee is claimed, and charged to another line of its record that names its account" }
                    }
                }
                require(line.rows.isNotEmpty() && rows.containsAll(line.rows)) { "Missing source row" }
                require(line.rows.none { it in unread }) { "An unread row also produced a line" }
                for (place in line.places) {
                    require(validPlace(place)) { "Missing input evidence" }
                    if (place is Place.Cell) {
                        require(SourceRow(place.sheet, place.row) in line.rows) {
                            "Input evidence belongs to an unlinked row"
                        }
                    }
                }
                requireFitsLedger(line.amount)
                line.subLines.forEach { requireFitsLedger(it.amount) }
                require(line.subLines.all { it.description.isNotBlank() }) { "Invalid sub-line" }
                val asset = line.asset.displayCode()
                require(!asset.isNullOrBlank()) { "Missing asset code" }
                asset
            }
        val movements = record.lines.indices.filter { record.lines[it].standing !is Standing.Stated }
        checkStatedLines(record, batch.comparison != null)
        if (batch.comparison != null) {
            checkComparisonShape(record.lines, assets)
        } else if (movements.isNotEmpty() || record.lines.isEmpty()) {
            checkLineShape(record.copy(lines = movements.map(record.lines::get)), movements.map(assets::get))
        }
    }
}

/** A comparison can report multiple accounts and fee currencies in the same event. */
private fun checkComparisonShape(
    lines: List<ImportLine>,
    assets: List<String?>,
) {
    require(lines.isNotEmpty()) { "A comparison event needs movements" }
    val byAsset = lines.indices.filter { !lines[it].exchanged }.groupBy { assets[it] }
    require(
        byAsset.values.all { entries ->
            entries.fold(BigDecimal.ZERO) { sum, index -> sum + lines[index].amount }.compareTo(BigDecimal.ZERO) == 0
        },
    ) { "Comparison transfers must balance in each asset" }
    val exchange = lines.indices.filter { lines[it].exchanged }
    require(
        exchange.isEmpty() || (
            exchange.map { assets[it] }.distinct().size >= 2 &&
                exchange.map { lines[it].amount > BigDecimal.ZERO }.distinct().size == 2
        ),
    ) { "A comparison exchange needs both legs" }
}

/**
 * A transfer of one asset that adds up to zero, an exchange of two assets, half of an exchange, a trade (what one account
 * gave and what it received, all its own lines, one for each asset), or the one own line of a record with a gap in its event.
 */
private fun checkLineShape(
    record: ImportRecord,
    assets: List<String?>,
) {
    val principal = record.lines.indices.filter { record.lines[it].account !is LineAccount.FeeOf }
    // A standalone fee is itself the other side of a payment, unless the payment is half of an exchange.
    val alone = principal.singleOrNull()?.let { !record.lines[it].exchanged } == true
    val movements = if (alone && record.lines.size == 2) record.lines.indices.toList() else principal
    val lines = movements.map(record.lines::get)
    val movementAssets = movements.map(assets::get)
    val half = lines.singleOrNull()?.takeIf { it.exchanged && it.standing == Standing.Own }
    val owns = lines.count { it.standing == Standing.Own }
    val trade = lines.size >= 2 && owns == lines.size && lines.all { it.exchanged }
    val claims = lines.size >= 2 && owns == 0 && lines.none { it.exchanged }
    val partial =
        lines.singleOrNull()?.takeIf { !it.exchanged && it.standing == Standing.Own } != null &&
            record.gaps.any { it.kind == GapKind.PART }
    require(half != null || trade || partial || claims || passesThrough(lines) || (lines.size == 2 && owns == 1)) {
        "Invalid transfer lines"
    }
    if (trade) {
        val accounts = lines.map { (it.account as LineAccount.Reported).record.displayName() }
        require(accounts.distinct().size == 1) { "A trade gives and receives in one account" }
    }
    val exchange = lines.all { it.exchanged }
    require(exchange || lines.none { it.exchanged }) { "Both sides of an exchange must be marked exchanged" }
    require(record.lines.filter { it.account is LineAccount.FeeOf }.none { it.exchanged }) { "A fee is not a side of an exchange" }
    if (exchange) {
        val gives = lines.map { it.amount > BigDecimal.ZERO }
        // A sweep of small balances is one trade with a line for each coin.
        val assetCount = if (trade) lines.size else 2
        require(half != null || (movementAssets.distinct().size == assetCount && gives.distinct().size == 2)) {
            "An exchange gives one asset and receives another, and a trade has a line for each asset"
        }
        require(assets.all { it in movementAssets }) { "A fee in another asset needs its own movement" }
    } else if (!partial) {
        require(
            assets.distinct().size == 1 &&
                record.lines.fold(BigDecimal.ZERO) { sum, line -> sum + line.amount }.compareTo(BigDecimal.ZERO) == 0,
        ) {
            "A transfer must balance in one currency"
        }
    }
}

/** Money in and out of one account, as Curve passes a card payment on: a claim, two own lines adding up to nothing, a claim. */
private fun passesThrough(lines: List<ImportLine>): Boolean {
    val owns = lines.filter { it.standing == Standing.Own }
    if (lines.size != PASSING_LINES || owns.size != 2 || owns.any { it.exchanged }) return false
    val accounts =
        owns.map { line -> (line.account as? LineAccount.Reported)?.record?.let { it.displayNameOrNull() } }
    return accounts[0] != null && accounts[0] == accounts[1] && (owns[0].amount + owns[1].amount).compareTo(BigDecimal.ZERO) == 0
}

/**
 * A stated figure moves nothing, so it has no parts, no figure of its own and no other side. A line and its own part never
 * count towards one figure, or it would count twice.
 */
private fun checkStatedLines(
    record: ImportRecord,
    comparison: Boolean,
) {
    val stated = record.lines.map { it.standing }.filterIsInstance<Standing.Stated>()
    require(!comparison || stated.isEmpty()) { "A comparison source only describes events" }
    require(!record.allBalances || stated.any { it.figure is StatedFigure.Balance }) { "Only balances can be all an account holds" }
    for (line in record.lines) {
        for (figure in line.figures + line.subLines.flatMap { it.figures }) {
            require(figure.subject.isNotBlank() && figure.figure.isNotBlank()) { "A figure needs a subject and a name" }
        }
        require(line.subLines.none { part -> part.figures.any { it in line.figures } }) { "A line and its part count towards one figure" }
        val figure = (line.standing as? Standing.Stated)?.figure ?: continue
        require(!line.exchanged && line.subLines.isEmpty() && line.figures.isEmpty()) { "A stated figure moves nothing" }
        if (figure is StatedFigure.Total) {
            require(figure.figure.subject.isNotBlank() && figure.figure.figure.isNotBlank()) { "A figure needs a subject and a name" }
            require(figure.from <= figure.to) { "A total's period ends before it starts" }
        }
    }
}

/** An order is about an account and two assets, once per source, and what it asks for is more than nothing. */
private fun checkOrders(
    batch: ImportBatch,
    validPlace: (Place) -> Boolean,
) {
    val orders = batch.orders
    require(orders.distinctBy { it.number }.size == orders.size) { "An order is reported twice" }
    for (order in orders) {
        val _ = requireNotNull(order.account.displayNameOrNull()) { "An order needs an account" }
        val asset = order.asset.displayCode()
        val against = order.against.displayCode()
        require(!asset.isNullOrBlank() && !against.isNullOrBlank() && asset != against) { "An order needs two assets" }
        listOfNotNull(order.quantity?.amount, order.limit).forEach(::requireFitsLedger)
        require(order.quantity?.amount?.let { it > BigDecimal.ZERO } != false) { "An order asks for more than nothing" }
        require(order.limit?.let { it > BigDecimal.ZERO } != false) { "An order's price is more than nothing" }
        require(order.attributes.all { [name, value] -> name.isNotBlank() && value.isNotBlank() })
        for (place in order.places) {
            require(validPlace(place)) {
                "Missing input cell"
            }
        }
    }
}

/** A payment passed on: the card, the account in, the account out, the payee. */
private const val PASSING_LINES = 4

internal fun requireOrdered(period: PayPeriod) =
    require(period.yearStart <= period.firstDate && period.firstDate <= period.lastDate) { "A pay period ends before it starts" }
