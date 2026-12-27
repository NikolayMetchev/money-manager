package com.moneymanager.ui.foundation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.moneymanager.presenter.core.PersonChoice
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows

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
