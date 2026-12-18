package com.moneymanager.core.strategy

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.SheetContent
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.ImportLine
import com.moneymanager.core.model.ImportRecord
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.csv.CsvParser
import com.moneymanager.regex.compileRegex
import com.moneymanager.regex.firstMatch
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

class CsvFile(
    val name: String,
    val bytes: ByteArray,
    val account: String?,
)

sealed interface Value {
    data class Column(
        val name: String,
    ) : Value

    data class Literal(
        val text: String,
    ) : Value

    data object SelectedAccount : Value

    data class Capture(
        val column: Column,
        val pattern: String,
        val prefix: String,
    ) : Value
}

data class Condition(
    val left: Value,
    val right: Value,
)

data class LineRule(
    val standing: Standing,
    val account: Value,
    val amount: Value,
    val negate: Boolean = false,
)

enum class DateOrder { DAY_FIRST, BASIC_ISO }

data class CsvStrategy(
    val name: String,
    val columns: Set<String>,
    val conditions: List<Condition>,
    val date: Value,
    val dateOrder: DateOrder,
    val utcTime: Value? = null,
    val description: Value,
    val asset: Value,
    val lines: List<LineRule>,
    val attributes: Map<String, Value> = emptyMap(),
)

suspend fun readCsvFile(
    file: CsvFile,
    producedAt: Instant,
    strategies: List<CsvStrategy> = bankStrategies,
): FileBatch? {
    val parsed = CsvParser().parse(file.bytes.decodeToString())
    val strategy = strategies.singleOrNull { parsed.headers.containsAll(it.columns) } ?: return null
    val rows = parsed.rows.mapIndexed { index, values -> SourceRow(0, index + 1) to values }.toMap()
    val records = mutableListOf<ImportRecord>()
    for ([row, values] in rows) {
        val input = Input(file.account, parsed.headers, row, values)
        if (!strategy.conditions.all { input.read(it.left)?.value == input.read(it.right)?.value }) return null
        records += input.readRecord(strategy) ?: return null
    }
    val checksum =
        CryptographyProvider.Default
            .get(SHA256)
            .hasher()
            .hash(file.bytes)
            .toHexString()
    val batch = ImportBatch(SourceKey(checksum), producedAt = producedAt, reading = Reading(strategy.name), records = records)
    return FileBatch(
        file.name,
        rows + (SourceRow(0, 0) to parsed.headers),
        batch,
        original = file.bytes,
        sheets = mapOf(0 to SheetContent(file.name, parsed.headers)),
    )
}

private data class Input(
    val account: String?,
    val columns: List<String>,
    val row: SourceRow,
    val values: List<String>,
) {
    fun read(value: Value): Fact<String>? =
        when (value) {
            is Value.Literal -> {
                Fact(value.text)
            }

            Value.SelectedAccount -> {
                account?.let { Fact(it) }
            }

            is Value.Column -> {
                val column = columns.indexOf(value.name)
                values.getOrNull(column)?.takeIf { it.isNotBlank() }?.let { Fact(it, listOf(Place.Cell(row.sheet, row.row, column))) }
            }

            is Value.Capture -> {
                read(value.column)?.let { cell ->
                    compileRegex(value.pattern)
                        .firstMatch(cell.value)
                        ?.takeIf { it.value == cell.value }
                        ?.groupValues
                        ?.get(1)
                        ?.let { Fact(value.prefix + it, cell.places) }
                }
            }
        }

    fun readRecord(strategy: CsvStrategy): ImportRecord? {
        val dateText = read(strategy.date)?.value ?: return null
        val date = parseDate(dateText, strategy.dateOrder) ?: return null
        val time =
            strategy.utcTime?.let { column ->
                val utcTime = read(column)?.value ?: return null
                val instant = runCatching { Instant.parse("${date}T${utcTime}Z") }.getOrNull() ?: return null
                EventTime.Exact(instant)
            } ?: EventTime.DateOnly(date)
        val description = read(strategy.description)?.value.orEmpty()
        val asset = read(strategy.asset) ?: return null
        val lines = strategy.lines.map { readLine(it, asset) ?: return null }
        val attributes = strategy.attributes.mapNotNull { (name, value) -> read(value)?.value?.let { name to it } }.toMap()
        return ImportRecord(time, description, attributes = attributes, lines = lines)
    }

    private fun readLine(
        rule: LineRule,
        asset: Fact<String>,
    ): ImportLine? {
        val name = read(rule.account) ?: return null
        val amount = read(rule.amount) ?: return null
        val decimal = runCatching { BigDecimal(amount.value) }.getOrNull() ?: return null
        return ImportLine(
            rule.standing,
            LineAccount.Reported(AccountRecord(listOf(name), emptyList())),
            AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(asset.value), asset.places))),
            if (rule.negate) -decimal else decimal,
            setOf(row),
            amount.places,
        )
    }
}

private fun parseDate(
    text: String,
    order: DateOrder,
): LocalDate? =
    runCatching {
        when (order) {
            DateOrder.BASIC_ISO -> LocalDate.parse(text, LocalDate.Formats.ISO_BASIC)
            DateOrder.DAY_FIRST -> LocalDate.parse(text.split('/').asReversed().joinToString("-"))
        }
    }.getOrNull()
