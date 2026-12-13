package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.sampledata.DataSize
import com.moneymanager.sampledata.GenerationProgress
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.ui.components.SettingsSectionCard
import com.moneymanager.ui.foundation.LocalImportEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Fills the database with made-up data, after a warning. */
@Composable
internal fun SampleDataCard(
    currencyRepository: CurrencyReadRepository,
    maintenance: Maintenance,
) {
    val importEngine = LocalImportEngine.current
    var showWarningDialog by remember { mutableStateOf(false) }
    var isGenerating by remember { mutableStateOf(false) }
    var showProgressDialog by remember { mutableStateOf(false) }
    var sampleDataSize by remember { mutableStateOf(DataSize.SMALL) }
    var generationProgress by remember { mutableStateOf(GenerationProgress()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberSchemaAwareCoroutineScope()

    SettingsSectionCard(title = "Developer") {
        Button(
            onClick = {
                errorMessage = null
                successMessage = null
                showWarningDialog = true
            },
            enabled = !isGenerating,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isGenerating) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Text("Generate Sample Data")
            }
        }

        errorMessage?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        successMessage?.let { success ->
            Text(
                text = success,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    // Warning Dialog
    if (showWarningDialog) {
        AlertDialog(
            onDismissRequest = { showWarningDialog = false },
            title = { Text("Generate Sample Data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "This creates accounts, people, categories, crypto assets, transactions " +
                            "(including fees, pass-throughs and conversions), trades and exchange orders " +
                            "spanning 2015-2025. This operation cannot be easily undone.",
                    )
                    DataSize.entries.forEach { option ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier =
                                Modifier.selectable(
                                    selected = sampleDataSize == option,
                                    onClick = { sampleDataSize = option },
                                ),
                        ) {
                            RadioButton(
                                selected = sampleDataSize == option,
                                onClick = { sampleDataSize = option },
                            )
                            Text("${option.label} — ${option.accountCount} accounts")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWarningDialog = false
                        isGenerating = true
                        showProgressDialog = true
                        generationProgress = GenerationProgress()

                        scope.launch {
                            try {
                                val progressFlow = MutableStateFlow(GenerationProgress())

                                // Collect progress updates
                                launch {
                                    progressFlow.collect { progress ->
                                        generationProgress = progress
                                    }
                                }

                                // Generate sample data
                                generateSampleData(
                                    currencyRepository = currencyRepository,
                                    importEngine = importEngine,
                                    maintenance = maintenance,
                                    progressFlow = progressFlow,
                                    size = sampleDataSize,
                                )

                                // The final counts come from the flow itself: the collector above feeds the
                                // progress dialog and may not have delivered the last emission yet.
                                val finalProgress = progressFlow.value
                                successMessage = "Sample data generated successfully! " +
                                    "Created ${finalProgress.accountsCreated} accounts, " +
                                    "${finalProgress.transactionsCreated} transactions, " +
                                    "${finalProgress.tradesCreated} trades and " +
                                    "${finalProgress.ordersCreated} orders."
                                showProgressDialog = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (expected: Exception) {
                                errorMessage = "Failed to generate sample data: ${expected.message}"
                                showProgressDialog = false
                            } finally {
                                isGenerating = false
                            }
                        }
                    },
                ) {
                    Text("Generate")
                }
            },
            dismissButton = {
                TextButton(onClick = { showWarningDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    // Progress Dialog
    if (showProgressDialog) {
        AlertDialog(
            // Cannot dismiss during generation
            onDismissRequest = { },
            title = { Text("Generating Sample Data") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = generationProgress.currentOperation,
                        style = MaterialTheme.typography.bodyMedium,
                    )

                    LinearProgressIndicator(
                        progress = { generationProgress.fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        text =
                            "Created ${generationProgress.accountsCreated}/${generationProgress.totalAccounts} accounts, " +
                                "${generationProgress.transactionsCreated}/${generationProgress.totalTransactions} transactions, " +
                                "${generationProgress.tradesCreated}/${generationProgress.totalTrades} trades, " +
                                "${generationProgress.ordersCreated}/${generationProgress.totalOrders} orders",
                        style = MaterialTheme.typography.bodySmall,
                    )

                    Text(
                        text = "${(generationProgress.fraction * 100).toInt()}% complete",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = { },
        )
    }
}
