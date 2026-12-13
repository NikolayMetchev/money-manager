package com.moneymanager.ui.screens.csvstrategy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.selectForImport
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.importFileKind
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.humanreadable.HumanReadable
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import kotlinx.coroutines.flow.first

/**
 * Picks a staged file for the strategy editor to use as its sample. The files of [strategy]'s kind that match it (see
 * [matchingSampleImports], with [strategy] as edited so far in place of its saved version) are listed; the files that
 * don't are listed only once asked for. A strategy not created yet ([isNew]) matches nothing, so every file is listed.
 */
@Composable
fun SelectSampleFileDialog(
    strategy: CsvImportStrategy,
    isNew: Boolean,
    csvImportRepository: CsvImportReadRepository,
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    onSelected: (CsvImport) -> Unit,
    onDismiss: () -> Unit,
) {
    val kind = sampleFileKindOf(strategy)
    val allImports by csvImportRepository.getAllImports().collectAsStateWithSchemaErrorHandling(initial = null)
    val strategies by csvImportStrategyRepository.getAllStrategies().collectAsStateWithSchemaErrorHandling(initial = null)
    var candidates by remember { mutableStateOf<List<CsvImport>?>(null) }
    LaunchedEffect(allImports, kind) {
        val imports = allImports ?: return@LaunchedEffect
        val pdfImportIds = csvImportRepository.getPdfImportIds()
        candidates =
            imports.filter {
                when {
                    it.id in pdfImportIds -> SampleFileKind.PDF
                    else -> sampleFileKindOf(importFileKind(it.originalFileName)) ?: SampleFileKind.CSV
                } == kind
            }
    }
    var matching by remember { mutableStateOf<Set<CsvImportId>?>(null) }
    LaunchedEffect(candidates, strategies, strategy, isNew) {
        matching = null
        val files = candidates ?: return@LaunchedEffect
        val saved = strategies ?: return@LaunchedEffect
        matching =
            if (isNew) {
                emptySet()
            } else {
                val withEdits = saved.filter { it.id != strategy.id } + strategy
                matchingSampleImports(files, strategy.id) { file ->
                    // Only getImport reads a file's columns, which selection needs.
                    csvImportRepository.getImport(file.id).first()?.let { withEdits.selectForImport(it, csvImportRepository)?.id }
                }
            }
    }
    var showAll by remember { mutableStateOf(isNew) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a sample $kind file") },
        text = {
            val files = candidates
            val matched = matching
            if (files == null || matched == null) {
                Box(modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                val [matchingFiles, otherFiles] = files.partition { it.id in matched }
                Column {
                    if (!isNew) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { showAll = !showAll },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = showAll, onCheckedChange = { showAll = it })
                            Text("Show files that don't match", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    val listed = if (showAll) files else matchingFiles
                    if (listed.isEmpty()) {
                        Text(
                            text =
                                when {
                                    files.isEmpty() -> "No downloaded $kind files. Import one first to use as sample data."
                                    else -> "No downloaded files match this strategy."
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(matchingFiles.size, key = { matchingFiles[it].id.toString() }) {
                                SampleFileCard(matchingFiles[it], onSelected)
                            }
                            if (showAll && otherFiles.isNotEmpty()) {
                                if (!isNew) {
                                    item(key = "not-matching") {
                                        Text(
                                            "Not matching",
                                            style = MaterialTheme.typography.labelLarge,
                                            modifier = Modifier.padding(top = 8.dp),
                                        )
                                    }
                                }
                                items(otherFiles.size, key = { otherFiles[it].id.toString() }) {
                                    SampleFileCard(otherFiles[it], onSelected)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun SampleFileCard(
    csvImport: CsvImport,
    onSelected: (CsvImport) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onSelected(csvImport) },
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Text(
                text = csvImport.originalFileName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${csvImport.rowCount} rows, ${csvImport.columnCount} columns",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Imported ${HumanReadable.timeAgo(csvImport.importTimestamp)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
