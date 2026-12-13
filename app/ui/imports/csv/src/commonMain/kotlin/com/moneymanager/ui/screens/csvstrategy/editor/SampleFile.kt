package com.moneymanager.ui.screens.csvstrategy.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.csvstrategy.documentKind
import com.moneymanager.domain.model.ofx.OfxColumns
import com.moneymanager.domain.model.qif.QifColumns
import com.moneymanager.domain.model.rules.StrategyRule
import kotlin.uuid.Uuid

/** What the editor read from its sample file: none at all ([NONE]), or an import's columns, rows and PDF lines. */
internal data class SampleData(
    val import: CsvImport?,
    val rows: List<CsvRow>,
    val pdfLines: List<PdfTextLine>,
) {
    companion object {
        val NONE = SampleData(import = null, rows = emptyList(), pdfLines = emptyList())
    }
}

/**
 * The columns a strategy declares without a sample file: its identification and optional columns (every column a file
 * it matches can have), the columns its PDF line rules assemble, or a QIF or OFX strategy's fixed columns.
 */
internal fun strategyColumnNames(
    identificationColumns: Set<String>,
    optionalColumns: Set<String>,
    pdfLineRules: List<StrategyRule>?,
    documentKind: ImportFileKind?,
): List<String> =
    (
        identificationColumns + optionalColumns +
            pdfLineRules?.let { PdfLineConfig(it).columns() }.orEmpty() +
            when (documentKind) {
                ImportFileKind.QIF -> QifColumns.headers
                ImportFileKind.OFX -> OfxColumns.headers
                else -> emptyList()
            }
    ).distinct()

internal fun strategyColumnNames(strategy: CsvImportStrategy): List<String> =
    strategyColumnNames(
        identificationColumns = strategy.config.identificationColumns,
        optionalColumns = strategy.config.optionalColumns,
        pdfLineRules = strategy.config.pdfLines?.rules,
        documentKind = strategy.documentKind(),
    )

/** [columns] followed by those of [extraNames] they lack, numbered on from them (no sample row holds a value for one). */
internal fun withDeclaredColumns(
    columns: List<CsvColumn>,
    extraNames: List<String>,
): List<CsvColumn> {
    val present = columns.map { it.originalName }.toSet()
    val firstIndex = (columns.maxOfOrNull { it.columnIndex } ?: -1) + 1
    return columns +
        extraNames
            .filterNot { it in present }
            .mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), firstIndex + i, name) }
}

/** The editor's sample file, and the way to choose, change or clear it. */
internal class SampleFileControl(
    val fileName: String?,
    val onChoose: () -> Unit,
    val onClear: () -> Unit,
)

/**
 * Offers a sample file where a field reads one: "Choose sample file…" with none, else the file's name with Change and
 * Clear. [purpose] says what a sample is for there.
 */
@Composable
internal fun SampleFileButton(
    control: SampleFileControl,
    purpose: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val fileName = control.fileName
        if (fileName == null) {
            Text(
                text = purpose,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = control.onChoose, enabled = enabled) { Text("Choose sample file…") }
        } else {
            Text(
                text = "Sample: $fileName",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            TextButton(onClick = control.onChoose, enabled = enabled) { Text("Change") }
            TextButton(onClick = control.onClear, enabled = enabled) { Text("Clear") }
        }
    }
}
