package com.moneymanager.ui.components.imports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import com.moneymanager.compose.filepicker.rememberFilePicker
import com.moneymanager.compose.filepicker.rememberFileSaver
import com.moneymanager.compose.scrollbar.VerticalScrollbarForLazyList
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.components.DestructiveConfirmDialog
import com.moneymanager.ui.components.ErrorMessageText
import com.moneymanager.ui.components.ScreenHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val logger = Logger.withTag("StrategyListScreen")

/** How one kind of import strategy is read, written and removed by [StrategyListScreen]. */
class StrategyListActions<T>(
    val name: (T) -> String,
    /** The lines shown under a strategy's name. */
    val details: (T) -> List<String>,
    /** The strategy as the JSON an export saves, to a file called after it plus [exportSuffix]. */
    val export: suspend (T) -> String,
    val exportSuffix: String,
    /** Reads a picked file; a throw is shown as the reason it could not be imported. */
    val import: suspend (String) -> Unit,
    val delete: suspend (T) -> Unit,
    val deleteConsequence: String,
)

/** The import strategies of one kind: browse, import, create, edit, export, audit and delete. */
@Composable
fun <T> StrategyListScreen(
    title: String,
    strategies: List<T>,
    actions: StrategyListActions<T>,
    emptyMessage: String,
    onBack: () -> Unit,
    onBrowseCatalog: () -> Unit,
    onEdit: (T) -> Unit,
    onAuditHistory: (T) -> Unit,
    /** Absent for a kind whose strategies are only created from somewhere else. */
    onCreate: (() -> Unit)? = null,
) {
    var pendingDelete by remember { mutableStateOf<T?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberSchemaAwareCoroutineScope()

    fun attempt(
        failureMessage: String,
        action: suspend () -> Unit,
    ) {
        errorMessage = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                logger.e(expected) { "$failureMessage: ${expected.message}" }
                errorMessage = "$failureMessage: ${expected.message}"
            }
        }
    }

    val fileSaver = rememberFileSaver(onResult = {})
    val filePicker =
        rememberFilePicker(
            mimeTypes = listOf("application/json"),
            onResult = { result ->
                if (result != null) attempt("Failed to import strategy") { actions.import(result.content) }
            },
        )

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenHeader(title = title, onBack = onBack) {
            TextButton(onClick = onBrowseCatalog) { Text("Browse catalog") }
            TextButton(onClick = { filePicker.launch() }) { Text("Import file") }
            onCreate?.let { TextButton(onClick = it) { Text("+ New") } }
        }

        errorMessage?.let { ErrorMessageText(it) }

        if (strategies.isEmpty()) {
            EmptyStrategies(emptyMessage, onBrowseCatalog)
        } else {
            val lazyListState = rememberLazyListState()
            Box(modifier = Modifier.weight(1f)) {
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier.fillMaxSize().padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(count = strategies.size) { index ->
                        val strategy = strategies[index]
                        StrategyCard(
                            name = actions.name(strategy),
                            details = actions.details(strategy),
                            onEdit = { onEdit(strategy) },
                            onAuditHistory = { onAuditHistory(strategy) },
                            onExport = {
                                attempt("Failed to export") {
                                    val json = actions.export(strategy)
                                    fileSaver.launch(exportFileName(actions.name(strategy), actions.exportSuffix), json)
                                }
                            },
                            onDelete = { pendingDelete = strategy },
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

    pendingDelete?.let { strategy ->
        DestructiveConfirmDialog(
            title = "Delete Strategy?",
            targetName = actions.name(strategy),
            consequence = actions.deleteConsequence,
            onConfirm = {
                actions.delete(strategy)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

internal fun exportFileName(
    name: String,
    suffix: String,
): String = name.replace(Regex("[^a-zA-Z0-9-_]"), "_") + suffix

@Composable
private fun EmptyStrategies(
    message: String,
    onBrowseCatalog: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = onBrowseCatalog) { Text("Browse the strategy catalog") }
        }
    }
}

@Composable
private fun StrategyCard(
    name: String,
    details: List<String>,
    onEdit: () -> Unit,
    onAuditHistory: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = name, style = MaterialTheme.typography.titleMedium)
                details.forEach { detail ->
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row {
                EmojiButton("🕒", "View audit history", onAuditHistory)
                IconButton(onClick = onExport) {
                    Icon(imageVector = Icons.Filled.Share, contentDescription = "Export")
                }
                EmojiButton("✏️", "Edit", onEdit)
                EmojiButton("🗑️", "Delete", onDelete)
            }
        }
    }
}

@Composable
private fun EmojiButton(
    emoji: String,
    description: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        Text(text = emoji, style = MaterialTheme.typography.titleMedium)
    }
}
