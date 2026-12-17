package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Outcome
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing

/** Checks the file transport and the transfer shapes the engine currently accepts. */
internal fun checkBatches(request: ImportRequest): List<FileBatch> {
    require(request.files.distinctBy { it.batch.source }.size == request.files.size) { "Conflicting actions for one source" }
    return request.files.onEach { file ->
        val batch = file.batch
        require(batch.source.value.isNotBlank() && file.fileName.isNotBlank()) { "Missing file identity" }
        require(batch.reading.strategy.isNotBlank()) { "Missing strategy" }
        require(batch.comparison == null && batch.entities.isEmpty()) { "Unsupported file batch" }
        require(batch.matchingWindow?.businessDays?.let { it >= 0 } != false) { "Invalid matching window" }
        require(file.rows.keys.all { it.sheet >= 0 && it.row >= 0 }) { "Invalid row address" }
        require(batch.unread.distinctBy { it.row }.size == batch.unread.size) { "Duplicate unread row" }
        require(batch.unread.all { it.row in file.rows && it.reason.isNotBlank() }) { "Invalid unread row" }
        val unread = batch.unread.map { it.row }.toSet()
        val identifiers = batch.records.flatMap { it.identifiers }
        require(identifiers.all { it.type.isNotBlank() && it.value.isNotBlank() }) { "Invalid transaction identifier" }
        require(identifiers.toSet().size == identifiers.size) { "A transaction identifier occurs on multiple records" }

        for (record in batch.records) {
            require(record.outcome == Outcome.Happened) { "Unsupported record outcome" }
            require(record.lines.size == 2 && record.lines.count { it.standing == Standing.Own } == 1) { "Invalid transfer lines" }
            val assets =
                record.lines.map { line ->
                    val account = (line.account as? LineAccount.Reported)?.record
                    require(account != null && runCatching { account.displayName() }.isSuccess) {
                        "Missing account name or unique identifier"
                    }
                    require(line.rows.isNotEmpty() && file.rows.keys.containsAll(line.rows)) { "Missing source row" }
                    require(line.rows.none { it in unread }) { "An unread row also produced a line" }
                    for (place in line.places) {
                        require(place is Place.Cell) { "Expected a file cell" }
                        val row = SourceRow(place.sheet, place.row)
                        require(row in line.rows && !file.rows[row]?.getOrNull(place.column).isNullOrEmpty()) { "Missing input cell" }
                    }
                    val currency =
                        line.asset.identifiers
                            .map { it.value }
                            .filterIsInstance<AssetIdentifier.CurrencyCode>()
                            .singleOrNull()
                    require(currency != null && currency.code.isNotBlank()) { "Missing currency code" }
                    currency.code.trim().uppercase()
                }
            require(
                assets.distinct().size == 1 &&
                    record.lines.fold(BigDecimal.ZERO) { sum, line -> sum + line.amount }.compareTo(BigDecimal.ZERO) == 0,
            ) {
                "A transfer must balance in one currency"
            }
        }
    }
}
