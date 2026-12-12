@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import com.moneymanager.domain.model.calendar.HolidayCalendar

/**
 * Picks a location: the holiday calendar whose business days a business-day reconcile window counts. Searchable by
 * code (`GBLO`), name or country. [noneLabel] names the choice of no location of its own (an account inheriting the
 * database's default, or a database without a default); null offers no such choice.
 */
@Composable
fun LocationPicker(
    calendars: List<HolidayCalendar>,
    selectedCode: String?,
    onLocationSelected: (String?) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    noneLabel: String? = null,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
) {
    val selected = calendars.find { it.id == selectedCode }

    SearchableDropdown(
        selectedText = selected?.label ?: selectedCode ?: noneLabel.orEmpty(),
        label = label,
        rows = { query ->
            DropdownRows(
                pinned = listOfNotNull(noneLabel?.let { none -> DropdownRow(none) { onLocationSelected(null) } }),
                options =
                    calendars
                        .filter { calendar ->
                            matchesQuery(query, calendar.id, calendar.name) ||
                                calendar.countries.any { it.equals(query.trim(), ignoreCase = true) }
                        }.map { calendar -> DropdownRow(calendar.label) { onLocationSelected(calendar.id) } },
            )
        },
        modifier = modifier,
        enabled = enabled,
        // A code no calendar answers to fails the next business-day import, so show it.
        isError = selectedCode != null && selected == null,
        focusRequester = focusRequester,
        onSubmit = onSubmit,
    )
}
