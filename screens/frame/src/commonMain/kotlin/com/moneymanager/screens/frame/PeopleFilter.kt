package com.moneymanager.screens.frame

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.moneymanager.pages.frame.PersonChoice
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows

/** The one filter by person, for the whole app: whoever is ticked in [chosen], or everyone when nobody is. */
@Composable
internal fun PeopleFilter(
    people: List<PersonChoice>,
    chosen: Set<Long>,
    onChoose: (Set<Long>) -> Unit,
    modifier: Modifier = Modifier,
) {
    PickerButton(
        label =
            when (chosen.size) {
                0 -> "Everyone"
                1 -> people.firstOrNull { it.id in chosen }?.name.orEmpty()
                else -> "${chosen.size} people"
            },
        rows = { query ->
            PickerRows(
                people.filter { it.name.contains(query, ignoreCase = true) }.map { person ->
                    PickerRow(person.name, checked = person.id in chosen, closesMenu = false) {
                        onChoose(if (person.id in chosen) chosen - person.id else chosen + person.id)
                    }
                },
                pinned = listOf(PickerRow("Everyone", marked = chosen.isEmpty()) { onChoose(emptySet()) }),
            )
        },
        modifier = modifier,
    )
}
