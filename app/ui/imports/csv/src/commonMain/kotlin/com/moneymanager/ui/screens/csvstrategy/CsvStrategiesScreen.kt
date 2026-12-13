package com.moneymanager.ui.screens.csvstrategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberFilePicker
import com.moneymanager.compose.filepicker.rememberFileSaver
import com.moneymanager.compose.scrollbar.VerticalScrollbarForLazyList
import com.moneymanager.database.json.CsvStrategyExportCodec
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CsvImportStrategyReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.strategy.CsvImportParseResult
import com.moneymanager.domain.strategy.CsvStrategyImportExport
import com.moneymanager.domain.strategy.StrategyLibrary
import com.moneymanager.humanreadable.HumanReadable
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun CsvStrategiesScreen(
    csvImportStrategyRepository: CsvImportStrategyReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    currencyRepository: CurrencyReadRepository,
    personRepository: PersonReadRepository,
    csvStrategyImportExport: CsvStrategyImportExport,
    strategyLibrary: StrategyLibrary,
    appVersion: AppVersion,
    onStrategyClick: (CsvImportStrategy) -> Unit = {},
    onBrowseCatalog: () -> Unit = {},
    onBack: () -> Unit = {},
    onEditStrategy: (CsvImportStrategyId) -> Unit = {},
    onAuditHistoryClick: (CsvImportStrategy) -> Unit = {},
    onStrategyUpdated: (String) -> Unit = {},
) {
    val strategies by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        csvImportStrategyRepository.getAllStrategies()
    }

    // Export state
    var strategyToExport by remember { mutableStateOf<CsvImportStrategy?>(null) }
    var exportJson by remember { mutableStateOf<String?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Import state
    var importParseResult by remember { mutableStateOf<CsvImportParseResult?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }

    // File saver for export
    val fileSaver =
        rememberFileSaver(
            onResult = {
                strategyToExport = null
                exportJson = null
            },
        )

    // File picker for import
    val filePicker =
        rememberFilePicker(
            mimeTypes = listOf("application/json"),
            onResult = { result ->
                if (result != null) {
                    scope.launch {
                        @Suppress("TooGenericExceptionCaught")
                        try {
                            val jsonContent = result.content
                            val export = CsvStrategyExportCodec.decode(jsonContent)
                            val parseResult = csvStrategyImportExport.parseExport(export)
                            importParseResult = parseResult
                            importError = null
                            exportError = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (expected: Exception) {
                            importError = "Failed to parse file: ${expected.message}"
                            importParseResult = null
                        }
                    }
                }
            },
        )

    // Handle export when strategy is selected
    LaunchedEffect(strategyToExport) {
        val strategy = strategyToExport
        if (strategy != null && exportJson == null) {
            @Suppress("TooGenericExceptionCaught")
            try {
                exportError = null
                val export =
                    csvStrategyImportExport.toExport(
                        strategy = strategy,
                        appVersion = appVersion,
                    )
                val json = CsvStrategyExportCodec.encode(export)
                exportJson = json
                val fileName = "${strategy.name.replace(Regex("[^a-zA-Z0-9-_]"), "_")}.json"
                fileSaver.launch(fileName, json)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                strategyToExport = null
                exportJson = null
                exportError = "Failed to export: ${expected.message}"
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(16.dp),
        ) {
            StrategiesHeader(
                onBack = onBack,
                onBrowseCatalog = onBrowseCatalog,
                onImportClick = { filePicker.launch() },
            )

            // Show import error if any
            importError?.let { error ->
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            exportError?.let { error ->
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            StrategyList(
                strategies = strategies,
                onBrowseCatalog = onBrowseCatalog,
                onEdit = { strategy ->
                    onStrategyClick(strategy)
                    onEditStrategy(strategy.id)
                },
                onExport = { strategy ->
                    exportJson = null
                    exportError = null
                    strategyToExport = strategy
                },
                onAuditHistoryClick = onAuditHistoryClick,
            )
        }
    }

    // Show import dialog when a strategy file has been parsed
    val currentParseResult = importParseResult
    if (currentParseResult != null) {
        ImportStrategyDialog(
            appVersion = appVersion,
            onStrategyUpdated = onStrategyUpdated,
            parseResult = currentParseResult,
            csvImportStrategyRepository = csvImportStrategyRepository,
            strategyLibrary = strategyLibrary,
            accountRepository = accountRepository,
            categoryRepository = categoryRepository,
            currencyRepository = currencyRepository,
            personRepository = personRepository,
            onDismiss = {
                importParseResult = null
                importError = null
            },
            onImportSuccess = {
                importParseResult = null
                importError = null
            },
        )
    }
}

@Composable
private fun StrategiesHeader(
    onBack: () -> Unit,
    onBrowseCatalog: () -> Unit,
    onImportClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                Text("<", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = "Import Strategies",
                style = MaterialTheme.typography.headlineMedium,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBrowseCatalog) {
                Text("Browse catalog")
            }
            // Import button
            IconButton(onClick = onImportClick) {
                Text(
                    text = "\u2B73",
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
    }
}

/** The strategies, or how to get one. */
@Composable
private fun ColumnScope.StrategyList(
    strategies: List<CsvImportStrategy>,
    onBrowseCatalog: () -> Unit,
    onEdit: (CsvImportStrategy) -> Unit,
    onExport: (CsvImportStrategy) -> Unit,
    onAuditHistoryClick: (CsvImportStrategy) -> Unit,
) {
    if (strategies.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "No import strategies yet",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text =
                        """
                        |To create a strategy, go to Imports → Files,
                        |select a file, and click "Create Strategy"
                        """.trimMargin(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onBrowseCatalog) {
                    Text("Browse the strategy catalog")
                }
            }
        }
    } else {
        val lazyListState = rememberLazyListState()
        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                state = lazyListState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(strategies) { strategy ->
                    CsvStrategyCard(
                        strategy = strategy,
                        onEditClick = { onEdit(strategy) },
                        onExportClick = { onExport(strategy) },
                        onAuditClick = { onAuditHistoryClick(strategy) },
                    )
                }
            }
            VerticalScrollbarForLazyList(
                lazyListState = lazyListState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
    }
}

@Composable
fun CsvStrategyCard(
    strategy: CsvImportStrategy,
    onEditClick: () -> Unit,
    onExportClick: () -> Unit,
    onAuditClick: () -> Unit = {},
) {
    var showDeleteDialog by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strategy.name,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "${strategy.config.identificationColumns.size} identification columns",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${strategy.config.fieldMappings.size} field mappings",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Updated ${HumanReadable.timeAgo(strategy.updatedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row {
                IconButton(
                    onClick = onAuditClick,
                    modifier = Modifier.semantics { contentDescription = "View audit history" },
                ) {
                    Text(
                        text = "🕒",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                IconButton(
                    onClick = onExportClick,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = "Export",
                    )
                }
                IconButton(
                    onClick = onEditClick,
                ) {
                    Text(
                        text = "\u270F\uFE0F",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                IconButton(
                    onClick = { showDeleteDialog = true },
                ) {
                    Text(
                        text = "\uD83D\uDDD1\uFE0F",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }

    if (showDeleteDialog) {
        DeleteCsvStrategyDialog(
            strategy = strategy,
            onDismiss = { showDeleteDialog = false },
        )
    }
}
