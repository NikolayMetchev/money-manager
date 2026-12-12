@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.PersonAttributeReadRepository

/**
 * A searchable single-person picker, like [CurrencyPicker]: typing filters [people] by name, and the
 * menu's first row creates a new person, who is then picked.
 *
 * @param people the people the menu offers; the caller leaves out the ones it can't take.
 * @param selectedName the name shown while collapsed, empty for an empty picker.
 */
@Composable
fun PersonPicker(
    people: List<Person>,
    selectedName: String,
    onPersonSelected: (PersonId) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    personAttributeRepository: PersonAttributeReadRepository? = null,
    attributeTypeRepository: AttributeTypeReadRepository? = null,
) {
    var showCreatePersonDialog by remember { mutableStateOf(false) }

    SearchableDropdown(
        selectedText = selectedName,
        label = label,
        rows = { query ->
            DropdownRows(
                pinned = listOf(DropdownRow("+ Create New Person") { showCreatePersonDialog = true }),
                options =
                    people
                        .filter { matchesQuery(query, it.fullName) }
                        .map { person -> DropdownRow(person.fullName) { onPersonSelected(person.id) } },
            )
        },
        modifier = modifier,
        enabled = enabled,
    )

    if (showCreatePersonDialog) {
        EditPersonDialog(
            personToEdit = null,
            onPersonCreated = onPersonSelected,
            onDismiss = { showCreatePersonDialog = false },
            personAttributeRepository = personAttributeRepository,
            attributeTypeRepository = attributeTypeRepository,
        )
    }
}
