@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.PersonAttributeReadRepository
import com.moneymanager.ui.util.ExposedDropdownMenu
import com.moneymanager.ui.util.onEnterKeyDown

@Composable
internal fun AccountDialogContent(
    accountState: AccountDialogState,
    categories: List<Category>,
    modifier: Modifier = Modifier,
    nameFocusRequester: FocusRequester? = null,
    onNameSubmit: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AccountBasicsFields(
            name = accountState.name,
            onNameChange = { accountState.name = it },
            categories = categories,
            selectedCategoryId = accountState.selectedCategoryId,
            selectedCategoryName = accountState.selectedCategoryName,
            expanded = accountState.categoryExpanded,
            isSaving = accountState.isSaving,
            onExpandedChange = { accountState.categoryExpanded = it },
            onCategorySelected = accountState::selectCategory,
            onCreateCategoryClick = { accountState.showCreateCategoryDialog = true },
            nameFocusRequester = nameFocusRequester,
            nameIsError = accountState.nameError,
            onNameSubmit = onNameSubmit,
        )

        content()
    }
}

@Composable
internal fun AccountBasicsFields(
    name: String,
    onNameChange: (String) -> Unit,
    categories: List<Category>,
    selectedCategoryId: Long,
    selectedCategoryName: String?,
    expanded: Boolean,
    isSaving: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onCategorySelected: (Long) -> Unit,
    onCreateCategoryClick: () -> Unit,
    nameFocusRequester: FocusRequester? = null,
    nameIsError: Boolean = false,
    onNameSubmit: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text("Account Name") },
        modifier =
            Modifier
                .fillMaxWidth()
                .let { if (nameFocusRequester != null) it.focusRequester(nameFocusRequester) else it }
                .let { if (onNameSubmit != null) it.onEnterKeyDown(onNameSubmit) else it },
        singleLine = true,
        enabled = !isSaving,
        isError = nameIsError,
    )

    AccountCategorySelector(
        categories = categories,
        selectedCategoryId = selectedCategoryId,
        selectedCategoryName = selectedCategoryName,
        expanded = expanded,
        isSaving = isSaving,
        onExpandedChange = onExpandedChange,
        onCategorySelected = onCategorySelected,
        onCreateCategoryClick = onCreateCategoryClick,
    )
}

/**
 * The account dialogs' owners: a [PersonPicker] per owner, each with a Remove button, and an empty one
 * below them that adds another. Each picker offers only the people no other row has picked.
 */
@Composable
internal fun AccountOwnersSection(
    people: List<Person>,
    selectedOwnerIds: Set<Long>,
    isSaving: Boolean,
    onSelectionChange: (Set<Long>) -> Unit,
    personAttributeRepository: PersonAttributeReadRepository?,
    attributeTypeRepository: AttributeTypeReadRepository?,
) {
    val owners = selectedOwnerIds.toList()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = "Owners", style = MaterialTheme.typography.labelMedium)
        owners.forEachIndexed { index, ownerId ->
            key(ownerId) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PersonPicker(
                        people = people.filter { it.id.id == ownerId || it.id.id !in selectedOwnerIds },
                        // A person just created, or still loading, isn't in people yet.
                        selectedName = people.find { it.id.id == ownerId }?.fullName ?: "Loading…",
                        onPersonSelected = { picked ->
                            onSelectionChange(owners.map { if (it == ownerId) picked.id else it }.toSet())
                        },
                        label = "Owner ${index + 1}",
                        modifier = Modifier.weight(1f),
                        enabled = !isSaving,
                        personAttributeRepository = personAttributeRepository,
                        attributeTypeRepository = attributeTypeRepository,
                    )
                    TextButton(
                        onClick = { onSelectionChange(selectedOwnerIds - ownerId) },
                        enabled = !isSaving,
                    ) {
                        Text("Remove")
                    }
                }
            }
        }
        PersonPicker(
            people = people.filter { it.id.id !in selectedOwnerIds },
            selectedName = "",
            onPersonSelected = { picked -> onSelectionChange(selectedOwnerIds + picked.id) },
            label = "Add owner",
            modifier = Modifier.fillMaxWidth(),
            enabled = !isSaving,
            personAttributeRepository = personAttributeRepository,
            attributeTypeRepository = attributeTypeRepository,
        )
    }
}

@Composable
internal fun AccountCategorySelector(
    categories: List<Category>,
    selectedCategoryId: Long,
    selectedCategoryName: String?,
    expanded: Boolean,
    isSaving: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onCategorySelected: (Long) -> Unit,
    onCreateCategoryClick: () -> Unit,
) {
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { onExpandedChange(!expanded && !isSaving) },
    ) {
        OutlinedTextField(
            value =
                selectedCategoryName
                    ?: categories.find { it.id == selectedCategoryId }?.name
                    ?: "Uncategorized",
            onValueChange = {},
            readOnly = true,
            label = { Text("Category") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            enabled = !isSaving,
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            categories.forEach { category ->
                DropdownMenuItem(
                    text = { Text(category.name) },
                    onClick = {
                        onCategorySelected(category.id)
                        onExpandedChange(false)
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("+ Create New Category") },
                onClick = {
                    onExpandedChange(false)
                    onCreateCategoryClick()
                },
            )
        }
    }
}
