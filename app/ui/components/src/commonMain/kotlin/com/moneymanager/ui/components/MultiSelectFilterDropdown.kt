@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * A searchable multi-select filter dropdown: a checkbox row per item plus an "All …" row that clears
 * the selection. Collapsed it shows a selection summary; expanded the text field becomes a search box
 * (like [AccountPicker]/[CurrencyPicker]).
 *
 * Every visible string is derived from [itemNoun] ("owner" → "Filter by owner", "All owners",
 * "3 owners"), so a call site normally passes only the data and the noun.
 *
 * @param itemNounPlural the plural of [itemNoun] — defaults to `itemNoun + "s"`, so only irregular
 *   nouns ("category", "entry") need to pass it.
 * @param itemKey stable identity of an item; the selection is a set of these.
 * @param itemLabel the text of an item's row in the menu.
 * @param selectedLabel the collapsed summary when exactly one item is selected — defaults to
 *   [itemLabel], and differs where the row carries more than the name (e.g. "GBP — Pound" vs "GBP").
 * @param searchText the text the typed query is matched against — defaults to [itemLabel].
 * @param fieldLabel the text field's label, for a call site too narrow for "Filter by …".
 * @param allLabel the text of the clear-selection row and of the collapsed summary when nothing is selected.
 * @param maxVisibleItems the most rows the menu lists at once, for a long list; typing narrows it.
 */
@Composable
fun <T, K> MultiSelectFilterDropdown(
    items: List<T>,
    selectedKeys: Set<K>,
    itemKey: (T) -> K,
    itemLabel: (T) -> String,
    itemNoun: String,
    onSelectionChange: (Set<K>) -> Unit,
    modifier: Modifier = Modifier,
    itemNounPlural: String = "${itemNoun}s",
    selectedLabel: (T) -> String = itemLabel,
    searchText: (T) -> String = itemLabel,
    fieldLabel: String = "Filter by $itemNoun",
    maxVisibleItems: Int = MAX_DROPDOWN_OPTIONS,
    allLabel: String = "All $itemNounPlural",
) {
    val selectionLabel =
        when (selectedKeys.size) {
            0 -> allLabel
            1 -> items.find { itemKey(it) in selectedKeys }?.let(selectedLabel) ?: "1 $itemNoun"
            else -> "${selectedKeys.size} $itemNounPlural"
        }

    SearchableDropdown(
        selectedText = selectionLabel,
        label = fieldLabel,
        rows = { query ->
            DropdownRows(
                pinned = listOf(DropdownRow(allLabel, closesMenu = false) { onSelectionChange(emptySet()) }),
                options =
                    items
                        .filter { matchesQuery(query, searchText(it)) }
                        .map { item ->
                            val key = itemKey(item)
                            val checked = key in selectedKeys
                            DropdownRow(itemLabel(item), checked = checked, closesMenu = false) {
                                onSelectionChange(if (checked) selectedKeys - key else selectedKeys + key)
                            }
                        },
            )
        },
        modifier = modifier,
        maxOptions = maxVisibleItems,
    )
}
