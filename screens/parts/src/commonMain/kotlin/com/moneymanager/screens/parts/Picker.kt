package com.moneymanager.screens.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** The most options a picker draws at once: it draws every row it shows, and some lists run to thousands. */
const val MAX_PICKER_OPTIONS = 100

// The options scroll on their own under the pinned rows, so they need a height of their own.
private val OPTIONS_HEIGHT = 240.dp

private val NARROWEST_MENU = 240.dp

private val CONSUMED_RELEASES = setOf(Key.DirectionDown, Key.DirectionUp, Key.Enter, Key.NumPadEnter)

/**
 * A row of a picker's menu.
 *
 * @param detail said quietly at the row's end, such as what tells two accounts of one name apart.
 * @param checked draws a box before the text, ticked or not, where several can be picked; null draws none.
 * @param marked draws a tick after the text, for the current choice.
 * @param closesMenu whether picking the row closes the menu.
 */
data class PickerRow(
    val text: String,
    val detail: String = "",
    val checked: Boolean? = null,
    val marked: Boolean = false,
    val closesMenu: Boolean = true,
    val onPick: () -> Unit,
)

/**
 * What a picker shows for what has been typed.
 *
 * @param options the rows that the query narrows; at most the menu's cap are drawn, in a list of their own.
 * @param pinned rows such as "+ Create …" or "None", above the options and never scrolled away by them.
 */
data class PickerRows(
    val options: List<PickerRow>,
    val pinned: List<PickerRow> = emptyList(),
)

/** The state of one open or closed menu, and what the keys do to it. */
@Stable
internal class PickerState {
    var open by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set

    // Where the keyboard has moved to; below zero until it has, when the query's first match stands in.
    private var moved by mutableIntStateOf(NOWHERE)

    fun show(open: Boolean) {
        this.open = open
        if (!open) query = ""
        moved = NOWHERE
    }

    fun type(text: String) {
        query = text
        open = true
        moved = NOWHERE
    }

    fun highlighted(
        content: PickerRows,
        maxOptions: Int,
    ): Int? {
        val options = minOf(content.options.size, maxOptions)
        val all = content.pinned.size + options
        return when {
            moved >= 0 -> moved.coerceAtMost(all - 1).takeIf { it >= 0 }
            query.isNotBlank() && options > 0 -> content.pinned.size
            else -> null
        }
    }

    fun pick(row: PickerRow) {
        row.onPick()
        if (row.closesMenu) show(false)
    }

    /** True if the key was the menu's. [tab] moves the focus on, forwards or back. */
    fun onKey(
        event: KeyEvent,
        content: PickerRows,
        maxOptions: Int,
        onSubmit: (() -> Unit)?,
        tab: (FocusDirection) -> Unit,
    ): Boolean {
        // A release left to others would reopen what Enter has just closed, or move the focus after an arrow.
        if (event.type != KeyEventType.KeyDown) return event.key in CONSUMED_RELEASES
        val all = content.pinned + content.options.take(maxOptions)

        fun move(step: Int) {
            if (!open) {
                show(true)
            } else if (all.isNotEmpty()) {
                val from = highlighted(content, maxOptions) ?: if (step > 0) NOWHERE else 0
                moved = (from + step).mod(all.size)
            }
        }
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
                if (open) {
                    highlighted(content, maxOptions)?.let { pick(all[it]) } ?: show(false)
                    true
                } else {
                    onSubmit?.invoke()
                    onSubmit != null
                }
            }

            // Taken only while open, so that Escape on a closed picker still closes the dialog around it.
            Key.Escape -> {
                open.also { if (it) show(false) }
            }

            Key.Tab -> {
                open.also {
                    if (it) {
                        show(false)
                        tab(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                    }
                }
            }

            else -> {
                false
            }
        }
    }

    private companion object {
        const val NOWHERE = -1
    }
}

/**
 * The one searchable picker. Closed it shows [chosen]; open, it is a search box whose text is handed to [rows].
 *
 * Down and Up open the menu and move through its rows, Enter picks the highlighted one and Escape or Tab closes it. A
 * typed query highlights its first match. With the menu closed, Enter calls [onSubmit], or else saves the form
 * around it.
 */
@Composable
fun Picker(
    label: String,
    chosen: String,
    rows: (query: String) -> PickerRows,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: String? = null,
    placeholder: String = "Type to search",
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
    maxOptions: Int = MAX_PICKER_OPTIONS,
    writes: Boolean = false,
) {
    val choosable = enabled && offered(writes)
    val state = remember { PickerState() }
    val open = state.open && choosable
    val content = if (open) rows(state.query) else PickerRows(emptyList())
    val focusManager = LocalFocusManager.current
    val submit = onSubmit ?: LocalSubmit.current
    val own = remember { FocusRequester() }
    val focus = focusRequester ?: own
    var width by remember { mutableIntStateOf(0) }
    val interactions = remember { MutableInteractionSource() }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { if (it is PressInteraction.Release) state.show(true) }
    }

    Field(label, modifier.alpha(if (choosable) 1f else DISABLED_ALPHA), error = error) {
        InputLine(wrong = error != null, modifier = Modifier.onSizeChanged { width = it.width }) {
            // With the keyboard in a closed picker, what is typed replaces what is chosen.
            var focused by remember { mutableStateOf(false) }
            val text = textState(if (open) state.query else chosen, state::type, selectAll = focused && !open)
            BasicTextField(
                text,
                Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .onFocusChanged { focused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        choosable && state.onKey(event, content, maxOptions, submit) { focusManager.moveFocus(it) }
                    }.semantics { contentDescription = label },
                enabled = choosable,
                textStyle = Theme.type.name.copy(color = Theme.colours.ink),
                lineLimits = TextFieldLineLimits.SingleLine,
                cursorBrush = SolidColor(Theme.colours.accent),
                interactionSource = interactions,
                decorator = { field ->
                    Box {
                        if (open && text.text.isEmpty()) {
                            Words(placeholder, style = Theme.type.name, color = Theme.colours.quiet)
                        }
                        field()
                    }
                },
            )
            Symbol(Icon.DOWN, Theme.colours.quiet, size = 14.dp)
        }
        if (open) {
            val menuWidth = with(LocalDensity.current) { width.toDp() }
            val place = remember { BelowAnchor() }
            // It mustn't take the focus: the keys are typed into the field above it.
            Popup(place, onDismissRequest = { state.show(false) }, properties = PopupProperties(focusable = false)) {
                PickerMenu(content, state.highlighted(content, maxOptions), maxOptions, menuWidth, place.tallest) {
                    state.pick(it)
                    focus.requestFocus()
                }
            }
        }
    }
}

/**
 * A word that opens the picker's menu, with a search box of its own: a filter such as "Asset", or "Choose".
 */
@Composable
fun PickerButton(
    label: String,
    rows: (query: String) -> PickerRows,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    maxOptions: Int = MAX_PICKER_OPTIONS,
    writes: Boolean = false,
) {
    val choosable = enabled && offered(writes)
    val state = remember { PickerState() }
    Column(modifier.alpha(if (choosable) 1f else DISABLED_ALPHA)) {
        Row(
            Modifier
                .clickable(enabled = choosable, role = Role.Button) { state.show(true) }
                .touchable(28.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = if (choosable) Theme.colours.accent else Theme.colours.quiet
            Words(label, style = Theme.type.small, color = color)
            Symbol(Icon.DOWN, color, size = 11.dp)
        }
        if (state.open && choosable) {
            val content = rows(state.query)
            val focus = remember { FocusRequester() }
            val focusManager = LocalFocusManager.current
            val place = remember { BelowAnchor() }
            Popup(place, onDismissRequest = { state.show(false) }, properties = PopupProperties(focusable = true)) {
                PickerMenu(content, state.highlighted(content, maxOptions), maxOptions, NARROWEST_MENU, place.tallest, search = {
                    InputLine(wrong = false, modifier = Modifier.padding(horizontal = 12.dp)) {
                        BasicTextField(
                            textState(state.query, state::type),
                            Modifier
                                .weight(1f)
                                .focusRequester(focus)
                                .onPreviewKeyEvent { event ->
                                    state.onKey(event, content, maxOptions, null) { focusManager.moveFocus(it) }
                                }.semantics { contentDescription = label },
                            textStyle = Theme.type.name.copy(color = Theme.colours.ink),
                            lineLimits = TextFieldLineLimits.SingleLine,
                            cursorBrush = SolidColor(Theme.colours.accent),
                        )
                    }
                }) { state.pick(it) }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
    }
}

private const val NOT_YET_KNOWN = -1

/**
 * Under what opened it, or over it where there is no room under it. [room] is the larger of the two, which the menu is
 * kept within, so that it never covers what opened it in a short window such as a phone's held sideways.
 */
private class BelowAnchor : PopupPositionProvider {
    private var room by mutableIntStateOf(NOT_YET_KNOWN)

    val tallest: Dp
        @Composable get() = if (room == NOT_YET_KNOWN) Dp.Infinity else with(LocalDensity.current) { room.toDp() }

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.left.coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val below = anchorBounds.bottom
        room = maxOf(anchorBounds.top, windowSize.height - below)
        val fits = below + popupContentSize.height <= windowSize.height
        val y = if (fits) below else (anchorBounds.top - popupContentSize.height).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}

@Composable
internal fun PickerMenu(
    content: PickerRows,
    highlighted: Int?,
    maxOptions: Int,
    width: Dp,
    tallest: Dp = Dp.Infinity,
    search: (@Composable () -> Unit)? = null,
    onPick: (PickerRow) -> Unit,
) {
    val options = content.options.take(maxOptions)
    Column(
        Modifier
            .width(maxOf(width, NARROWEST_MENU))
            .heightIn(max = tallest)
            .background(Theme.colours.sheet)
            .border(1.dp, Theme.colours.ink)
            .padding(vertical = 4.dp),
    ) {
        search?.invoke()
        content.pinned.forEachIndexed { index, row ->
            PickerRowLine(row, highlighted == index) { onPick(row) }
        }
        if (content.pinned.isNotEmpty() && options.isNotEmpty()) Rule()
        if (options.isNotEmpty()) {
            Column(Modifier.weight(1f, fill = false).heightIn(max = OPTIONS_HEIGHT).verticalScroll(rememberScrollState())) {
                options.forEachIndexed { index, row ->
                    PickerRowLine(row, highlighted == content.pinned.size + index) { onPick(row) }
                }
                val hidden = content.options.size - options.size
                if (hidden > 0) {
                    Words(
                        "$hidden more: type to narrow the list",
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        Theme.type.small,
                        Theme.colours.quiet,
                    )
                }
            }
        }
        if (content.pinned.isEmpty() && options.isEmpty()) {
            Words("Nothing fits", Modifier.padding(12.dp), Theme.type.small, Theme.colours.quiet)
        }
    }
}

@Composable
private fun PickerRowLine(
    row: PickerRow,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(highlighted) { if (highlighted) bringIntoView.bringIntoView() }
    Row(
        Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoView)
            .background(if (highlighted) Theme.colours.chosen else Theme.colours.sheet)
            .semantics { selected = highlighted }
            .clickable(role = Role.Button, onClick = onClick)
            .touchable(32.dp)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        row.checked?.let {
            Symbol(if (it) Icon.TICKED_BOX else Icon.BOX, Theme.colours.accent, size = 16.dp)
        }
        Words(row.text, Modifier.weight(1f), Theme.type.name)
        if (row.detail.isNotEmpty()) Words(row.detail, style = Theme.type.small, color = Theme.colours.quiet)
        if (row.marked) Symbol(Icon.TICK, Theme.colours.accent, size = 16.dp)
    }
}
