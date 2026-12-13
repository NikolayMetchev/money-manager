package com.moneymanager.ui.screens.csvstrategy.editor

import com.moneymanager.builtin.BuiltInCsvStrategies
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csvstrategy.FILE_NAME_COLUMN
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.qif.QifColumns
import com.moneymanager.domain.model.rules.CaptureTarget
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlin.uuid.Uuid

class SampleFileTest {
    @Test
    fun `a CSV strategy declares its identification and optional columns`() {
        assertEquals(
            listOf("Date", "Amount", "Hash"),
            strategyColumnNames(setOf("Date", "Amount"), setOf("Hash"), pdfLineRules = null, documentKind = null),
        )
    }

    @Test
    fun `a PDF strategy declares the columns its line rules assemble`() {
        val rules =
            listOf(
                StrategyRule(
                    actions = listOf(RuleAction.Capture(PdfLineConfig.TEXT, "(?<date>\\d+) (?<amount>\\S+)", CaptureTarget.NEW_ROW)),
                ),
            )

        assertEquals(
            PdfLineConfig.BASE_COLUMNS + listOf("date", "amount"),
            strategyColumnNames(emptySet(), emptySet(), rules, documentKind = null),
        )
    }

    @Test
    fun `a QIF strategy declares every QIF column`() {
        assertEquals(
            QifColumns.headers,
            strategyColumnNames(setOf(QifColumns.headers.first()), emptySet(), pdfLineRules = null, ImportFileKind.QIF),
        )
    }

    @Test
    fun `declared columns a sample lacks are numbered after its own`() {
        val sample = listOf(CsvColumn(CsvColumnId(Uuid.random()), 0, "Date"), CsvColumn(CsvColumnId(Uuid.random()), 1, "Amount"))

        val columns = withDeclaredColumns(sample, listOf("Amount", "Hash"))

        assertEquals(listOf("Date" to 0, "Amount" to 1, "Hash" to 2), columns.map { it.originalName to it.columnIndex })
    }

    @Test
    fun `every built-in strategy survives a no-op save with no sample file`() {
        // The editor opens with no sample: it seeds from the columns the strategy declares, and must not drop a mapping.
        BuiltInCsvStrategies.all(Instant.fromEpochMilliseconds(1_000), CurrencyId(1)).forEach { strategy ->
            val available = strategyColumnNames(strategy).toSet() + FILE_NAME_COLUMN + strategy.config.ruleColumns()

            val state = CsvStrategyEditorState(strategy, available)
            val rebuilt = buildStrategyFromEditorState(state, strategy.id, strategy.createdAt, strategy.updatedAt)

            assertEquals(strategy.config, rebuilt.config, strategy.name)
        }
    }
}
