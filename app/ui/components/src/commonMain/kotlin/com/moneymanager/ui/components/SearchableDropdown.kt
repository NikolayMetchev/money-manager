@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.ui.util.ExposedDropdownMenu
import com.moneymanager.ui.util.claimsEnterWhile

/** The most option rows a menu composes at once: it composes every row it holds, and some lists run to thousands. */
const val MAX_DROPDOWN_OPTIONS = 100

// The option list scrolls on its own under the pinned rows, so it needs a height of its own.
private val OPTION_LIST_HEIGHT = 240.dp

private val CONSUMED_RELEASES = setOf(Key.DirectionDown, Key.DirectionUp, Key.Enter, Key.NumPadEnter)

/**
 * A row of a [SearchableDropdown]'s menu.
 *
 * @param checked draws a tickbox before the text, ticked or not; null draws none.
 * @param marked draws a tick after the text, for the current choice.
 * @param closesMenu whether picking the row closes the menu.
 */
data class DropdownRow(
    val text: String,
    val checked: Boolean? = null,
    val marked: Boolean = false,
    val closesMenu: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * What a [SearchableDropdown]'s menu shows for a query.
 *
 * @param options the rows the query narrows; at most the menu's cap are shown, in their own scrolling list.
 * @param pinned rows such as "+ Create …" or "None", above the options and never scrolled away by them.
 */
data class DropdownRows(
    val options: List<DropdownRow>,
    val pinned: List<DropdownRow> = emptyList(),
)

/** Whether any of [texts] contains [query], ignoring case. A blank query matches everything. */
fun matchesQuery(
    query: String,
    vararg texts: String,
): Boolean = query.isBlank() || texts.any { it.contains(query, ignoreCase = true) }

/**
 * The one searchable dropdown. Collapsed it shows [selectedText]; open, the field is a search box whose text is
 * handed to [rows].
 *
 * Down and Up open the menu and move through its rows, Enter picks the highlighted one and Escape or Tab closes
 * the menu. A typed query highlights its first match. With the menu closed, Enter calls [onSubmit].
 */
@Composable
fun SearchableDropdown(
    selectedText: String,
    label: String,
    rows: (query: String) -> DropdownRows,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
    placeholder: String = "Type to search...",
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
    maxOptions: Int = MAX_DROPDOWN_OPTIONS,
) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // Where the keyboard has moved to; null until it has, when the query's first match stands in.
    var moved by remember { mutableStateOf<Int?>(null) }
    val focusManager = LocalFocusManager.current

    val isOpen = expanded && enabled
    val content = if (isOpen) rows(query) else DropdownRows(emptyList())
    val options = content.options.take(maxOptions)
    val all = content.pinned + options
    val highlighted =
        moved?.coerceAtMost(all.lastIndex)
            ?: content.pinned.size.takeIf { query.isNotBlank() && options.isNotEmpty() }

    fun setOpen(open: Boolean) {
        expanded = open
        if (!open) query = ""
        moved = null
    }

    fun pick(row: DropdownRow) {
        row.onClick()
        if (row.closesMenu) setOpen(false)
    }

    fun move(step: Int) {
        if (!isOpen) {
            setOpen(true)
        } else if (all.isNotEmpty()) {
            val from = highlighted ?: if (step > 0) -1 else 0
            moved = (from + step).mod(all.size)
        }
    }

    fun onKey(event: KeyEvent): Boolean {
        if (!enabled) return false
        // The anchor acts on releases as well as presses: an arrow's makes the menu take focus from the field, and
        // Enter's reopens what picking just closed.
        if (event.type != KeyEventType.KeyDown) return event.key in CONSUMED_RELEASES
        return when (event.key) {
            Key.DirectionDown -> {
                move(1)
                true
            }

            Key.DirectionUp -> {
                move(-1)
                true
            }

            Key.Enter, Key.NumPadEnter -> {
                if (isOpen) {
                    highlighted?.let { pick(all[it]) } ?: setOpen(false)
                    true
                } else {
                    onSubmit?.invoke()
                    onSubmit != null
                }
            }

            // Consumed only while open, so Escape on a closed dropdown still dismisses the dialog around it.
            Key.Escape -> {
                isOpen.also { if (it) setOpen(false) }
            }

            // The anchor would keep Tab for the menu, so it moves the focus on from here.
            Key.Tab -> {
                isOpen.also {
                    if (it) {
                        setOpen(false)
                        focusManager.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                    }
                }
            }

            else -> {
                false
            }
        }
    }

    ExposedDropdownMenuBox(
        expanded = isOpen,
        onExpandedChange = { if (enabled) setOpen(it) },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = if (isOpen) query else selectedText,
            onValueChange = {
                query = it
                expanded = true
                moved = null
            },
            label = { Text(label) },
            placeholder = { Text(placeholder) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isOpen) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    // Ahead of the anchor, whose own handling would otherwise take the arrows and Enter.
                    .onPreviewKeyEvent(::onKey)
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                    .claimsEnterWhile(isOpen)
                    .let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
            enabled = enabled,
            singleLine = true,
            isError = isError,
        )
        ExposedDropdownMenu(
            expanded = isOpen,
            onDismissRequest = { setOpen(false) },
        ) {
            content.pinned.forEachIndexed { index, row ->
                DropdownRowItem(row, highlighted == index) { pick(row) }
            }
            if (content.pinned.isNotEmpty() && options.isNotEmpty()) HorizontalDivider()
            if (options.isNotEmpty()) {
                Column(Modifier.heightIn(max = OPTION_LIST_HEIGHT).verticalScroll(rememberScrollState())) {
                    options.forEachIndexed { index, row ->
                        DropdownRowItem(row, highlighted == content.pinned.size + index) { pick(row) }
                    }
                    val hidden = content.options.size - options.size
                    if (hidden > 0) {
                        DropdownMenuItem(
                            text = { Text("$hidden more: type to narrow the list") },
                            onClick = {},
                            enabled = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DropdownRowItem(
    row: DropdownRow,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(highlighted) { if (highlighted) bringIntoView.bringIntoView() }
    val highlight = MaterialTheme.colorScheme.secondaryContainer
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                row.checked?.let {
                    Checkbox(checked = it, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                }
                Text(row.text)
                if (row.marked) {
                    Spacer(Modifier.weight(1f))
                    Text("✓", color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        onClick = onClick,
        modifier =
            Modifier
                .bringIntoViewRequester(bringIntoView)
                .let { if (highlighted) it.background(highlight).semantics { selected = true } else it },
    )
}
