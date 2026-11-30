@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.moneymanager.ui.util.ExposedDropdownMenu

/**
 * A searchable single-person picker, like [CurrencyPicker]: typing filters [people] by name, and the
 * menu's first row creates a new person, who is then picked.
 *
 * @param people the people the menu offers; the caller leaves out the ones it can't take.
 * @param selectedPerson the person shown while collapsed, or null for an empty picker.
 */
@Composable
fun PersonPicker(
    people: List<Person>,
    selectedPerson: Person?,
    onPersonSelected: (PersonId) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    personAttributeRepository: PersonAttributeReadRepository? = null,
    attributeTypeRepository: AttributeTypeReadRepository? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showCreatePersonDialog by remember { mutableStateOf(false) }

    val filteredPeople =
        remember(people, searchQuery) {
            if (searchQuery.isBlank()) people else people.filter { it.fullName.contains(searchQuery, ignoreCase = true) }
        }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = if (expanded) searchQuery else selectedPerson?.fullName.orEmpty(),
            onValueChange = { searchQuery = it },
            label = { Text(label) },
            placeholder = { Text("Type to search...") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
            enabled = enabled,
            singleLine = true,
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
                searchQuery = ""
            },
        ) {
            DropdownMenuItem(
                text = { Text("+ Create New Person") },
                onClick = {
                    showCreatePersonDialog = true
                    expanded = false
                    searchQuery = ""
                },
            )
            HorizontalDivider()
            filteredPeople.forEach { person ->
                DropdownMenuItem(
                    text = { Text(person.fullName) },
                    onClick = {
                        onPersonSelected(person.id)
                        expanded = false
                        searchQuery = ""
                    },
                )
            }
        }
    }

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
