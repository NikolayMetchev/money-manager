@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.strategy.CsvReferenceType
import com.moneymanager.domain.strategy.CsvResolution
import com.moneymanager.domain.strategy.CsvUnresolvedReference
import com.moneymanager.ui.util.ExposedDropdownMenu

/**
 * Row for resolving a single unresolved account/category/currency reference to an existing entity or a
 * new one. Shared by CSV strategy file import and the remote strategy-library pull flow.
 */
@Composable
fun ReferenceResolutionRow(
    reference: CsvUnresolvedReference,
    resolution: CsvResolution?,
    onResolutionChanged: (CsvResolution) -> Unit,
    accounts: List<Account>,
    categories: List<Category>,
    currencies: List<Currency>,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    enabled: Boolean,
) {
    var createNewName by remember { mutableStateOf(reference.name) }
    var showCreateAccountDialog by remember { mutableStateOf(false) }
    var selectedOption by remember(resolution) {
        mutableStateOf(
            when (resolution) {
                is CsvResolution.CreateNew -> "create"
                is CsvResolution.MapToExisting -> "existing:${resolution.id}"
                is CsvResolution.MapToExistingCurrency -> "existing:${resolution.id}"
                null -> null
            },
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = reference.name,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    val refType =
                        reference.type.name
                            .lowercase()
                            .replaceFirstChar { it.uppercase() }
                    val fieldName =
                        reference.fieldType
                            ?.name
                            ?.lowercase()
                            ?.replace("_", " ")
                            ?: "account mapping"
                    Text(
                        text = "$refType for $fieldName",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (resolution != null) {
                    Text(
                        "✓",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Picking from a menu both shows the choice here and reports it.
            val select: (String, CsvResolution) -> Unit = { option, chosen ->
                selectedOption = option
                onResolutionChanged(chosen)
            }
            val createNew: () -> Unit = { select("create", CsvResolution.CreateNew(createNewName)) }
            val rename: (String) -> Unit = { newName ->
                createNewName = newName
                onResolutionChanged(CsvResolution.CreateNew(newName))
            }

            when (reference.type) {
                CsvReferenceType.ACCOUNT -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MappingDropdown(
                            options =
                                accounts.map {
                                    MappingOption("existing:${it.id.id}", it.name, CsvResolution.MapToExisting(it.id.id))
                                },
                            selectedOption = selectedOption,
                            createdValue = "Create on import: $createNewName",
                            createItemLabel = "Create on import",
                            createFirst = false,
                            enabled = enabled,
                            onSelect = select,
                            onCreate = createNew,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { showCreateAccountDialog = true },
                            enabled = enabled,
                        ) {
                            Text("Create Account")
                        }
                    }

                    if (showCreateAccountDialog) {
                        CreateAccountDialog(
                            categoryRepository = categoryRepository,
                            personRepository = personRepository,
                            initialName = reference.name,
                            onDismiss = { showCreateAccountDialog = false },
                            onAccountCreated = { accountId ->
                                select("existing:${accountId.id}", CsvResolution.MapToExisting(accountId.id))
                            },
                        )
                    }
                }

                CsvReferenceType.CATEGORY -> {
                    MappingDropdown(
                        options =
                            categories.map {
                                MappingOption("existing:${it.id}", it.name, CsvResolution.MapToExisting(it.id))
                            },
                        selectedOption = selectedOption,
                        createdValue = "Create: $createNewName",
                        createItemLabel = "Create new category",
                        createFirst = true,
                        enabled = enabled,
                        onSelect = select,
                        onCreate = createNew,
                    )
                }

                CsvReferenceType.CURRENCY -> {
                    MappingDropdown(
                        options =
                            currencies.map {
                                MappingOption(
                                    key = "existing:${it.id.id}",
                                    label = "${it.code} - ${it.name}",
                                    resolution = CsvResolution.MapToExistingCurrency(it.id.id.toString()),
                                )
                            },
                        selectedOption = selectedOption,
                        createdValue = "Create: $createNewName",
                        createItemLabel = "Create new currency",
                        createFirst = true,
                        enabled = enabled,
                        onSelect = select,
                        onCreate = createNew,
                    )
                }
            }

            if (selectedOption == "create") {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = createNewName,
                    onValueChange = rename,
                    label = {
                        Text(
                            when (reference.type) {
                                CsvReferenceType.ACCOUNT -> "New account name"
                                CsvReferenceType.CATEGORY -> "New category name"
                                CsvReferenceType.CURRENCY -> "New currency code"
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = enabled,
                )
            }
        }
    }
}

/** An existing entity a reference can be mapped to. */
private data class MappingOption(
    val key: String,
    val label: String,
    val resolution: CsvResolution,
)

/** "Map to": the existing [options], and creating a new entity, listed before or after them. */
@Composable
private fun MappingDropdown(
    options: List<MappingOption>,
    selectedOption: String?,
    createdValue: String,
    createItemLabel: String,
    createFirst: Boolean,
    enabled: Boolean,
    onSelect: (String, CsvResolution) -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = !expanded },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value =
                if (selectedOption == "create") {
                    createdValue
                } else {
                    options.find { it.key == selectedOption }?.label ?: "Select..."
                },
            onValueChange = {},
            readOnly = true,
            label = { Text("Map to") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            enabled = enabled,
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            val createItem: @Composable () -> Unit = {
                DropdownMenuItem(
                    text = { Text(createItemLabel, color = MaterialTheme.colorScheme.primary) },
                    onClick = {
                        onCreate()
                        expanded = false
                    },
                )
            }
            if (createFirst) createItem()
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = {
                        onSelect(option.key, option.resolution)
                        expanded = false
                    },
                )
            }
            if (!createFirst) createItem()
        }
    }
}
