package com.moneymanager.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing

/** Whether there is more of a list on one side of what is shown. */
sealed interface ListPart {
    /** This is all of it, or the rest is read when it is scrolled to. */
    data object Quiet : ListPart

    data object Loading : ListPart

    /** It couldn't be read: the list says so in its place, and offers to try again. */
    data class Failed(
        val reason: String,
        val retry: () -> Unit,
    ) : ListPart
}

/** This many rows from an end, the next part is asked for. */
private const val NEAR = 20

private const val PAGE_OF_ROWS = 10

/**
 * The one list of the app. It draws only what is in sight, so it can be as long as there is memory for keys, and asks
 * for more when it is scrolled near an end ([onNearStart], [onNearEnd]).
 *
 * [chosen] is the key of the row whose page is open. The arrow keys, Home, End and Page Up and Down move it, when
 * [onChoose] is given and the list or one of its rows has the focus. [heading] gives the words above the first row of
 * each run that has the same ones, such as a date. A caller that keeps [state] comes back to the same place.
 */
@Composable
fun <T> RowList(
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    chosen: Any? = null,
    onChoose: ((T) -> Unit)? = null,
    heading: ((T) -> String)? = null,
    earlier: ListPart = ListPart.Quiet,
    later: ListPart = ListPart.Quiet,
    onNearStart: () -> Unit = {},
    onNearEnd: () -> Unit = {},
    row: @Composable (T) -> Unit,
) {
    // A part that says something is an item of its own, before the rows.
    val before = if (earlier == ListPart.Quiet) 0 else 1
    val chosenIndex = remember(items, chosen) { items.indexOfFirst { key(it) == chosen } }

    val nearStart by remember(state) { derivedStateOf { state.firstVisibleItemIndex < NEAR } }
    val nearEnd by remember(state, items.size) {
        derivedStateOf {
            val last =
                state.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index
            last != null && last >= items.size - NEAR
        }
    }
    val start by rememberUpdatedState(onNearStart)
    val end by rememberUpdatedState(onNearEnd)
    LaunchedEffect(nearStart, items.size) { if (nearStart && items.isNotEmpty()) start() }
    LaunchedEffect(nearEnd, items.size) { if (nearEnd) end() }

    // A row chosen from elsewhere, or by a key, is brought into the middle if it isn't in sight.
    LaunchedEffect(chosen, chosenIndex < 0) {
        if (chosenIndex < 0) return@LaunchedEffect
        val index = chosenIndex + before
        val layout = state.layoutInfo
        val seen =
            layout.visibleItemsInfo.any {
                it.index == index &&
                    it.offset >= layout.viewportStartOffset &&
                    it.offset + it.size <= layout.viewportEndOffset
            }
        if (!seen) state.scrollToItem(index, -(layout.viewportEndOffset - layout.viewportStartOffset) / 2)
    }

    fun move(to: Int): Boolean {
        val choose = onChoose ?: return false
        if (items.isEmpty()) return false
        choose(items[to.coerceIn(items.indices)])
        return true
    }

    LazyColumn(
        modifier.onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.DirectionDown -> move(chosenIndex + 1)
                Key.DirectionUp -> move(chosenIndex - 1)
                Key.PageDown -> move(chosenIndex + PAGE_OF_ROWS)
                Key.PageUp -> move(chosenIndex - PAGE_OF_ROWS)
                Key.MoveHome -> move(0)
                Key.MoveEnd -> move(items.lastIndex)
                else -> false
            }
        },
        state = state,
    ) {
        if (earlier != ListPart.Quiet) item(key = EarlierKey) { PartLine(earlier) }
        itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
            Column {
                if (heading != null) {
                    val words = heading(item)
                    if (index == 0 || heading(items[index - 1]) != words) {
                        Words(words, Modifier.padding(top = 10.dp, bottom = 4.dp), Theme.type.small, Theme.colours.quiet)
                        Rule(color = Theme.colours.ink)
                    }
                }
                row(item)
                Rule()
            }
        }
        if (later != ListPart.Quiet) item(key = LaterKey) { PartLine(later) }
    }
}

private object EarlierKey

private object LaterKey

@Composable
private fun PartLine(part: ListPart) {
    when (part) {
        ListPart.Quiet -> Unit
        ListPart.Loading -> Loading()
        is ListPart.Failed -> Problem(part.reason, retry = PageAction("Try again", run = part.retry))
    }
}

/** A ground that goes past the text on both sides, so that no figure moves out of its column. */
internal fun Modifier.ground(color: Color) =
    drawBehind {
        val past = 8.dp.toPx()
        drawRect(color, Offset(-past, 0f), Size(size.width + past * 2, size.height))
    }

/** What is settled is said quietly. What isn't has its sign and its colour as well. */
@Composable
fun Remark(
    says: String,
    modifier: Modifier = Modifier,
    standing: Standing? = null,
) {
    if (standing == null || !standing.needsAttention) {
        Words(says, modifier, Theme.type.small, Theme.colours.quiet)
        return
    }
    val sign = standing.sign()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Symbol(sign.icon, sign.color, Modifier.padding(top = 2.dp), 14.dp)
        Words(says, style = Theme.type.small, color = sign.color)
    }
}

/** What something is called, with its amounts at the end of the line, or under it when the type is large. */
@Composable
internal fun NameAndAmounts(
    modifier: Modifier = Modifier,
    amounts: @Composable ColumnScope.() -> Unit,
    name: @Composable ColumnScope.() -> Unit,
) {
    if (largeType) {
        Column(modifier) {
            name()
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, content = amounts)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), content = name)
            Column(horizontalAlignment = Alignment.End, content = amounts)
        }
    }
}

/**
 * A row of a list: a name and its amounts, with what else is said under them.
 *
 * @param about what tells it from others, under the name. With a [standing] that needs attention it has its sign.
 * @param date said before the name, in a column of its own.
 * @param note said under the amounts, such as "Saving".
 * @param amountFees what was charged on each of [amounts], in their order: each is said under its amount.
 * @param fees what else was charged, under the amounts: one is said on its line, and more are listed together.
 * @param after what an account held after it, in a column of its own.
 * @param ticked a box before it, ticked or not, where many can be chosen at once; null draws none.
 * @param struck for what didn't happen.
 */
@Composable
fun ListRow(
    name: String,
    modifier: Modifier = Modifier,
    about: String = "",
    standing: Standing? = null,
    date: String = "",
    amounts: List<Figure> = emptyList(),
    note: String = "",
    amountFees: List<List<Figure>> = emptyList(),
    fees: List<Figure> = emptyList(),
    after: String = "",
    chosen: Boolean = false,
    ticked: Boolean? = null,
    struck: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .ground(
                when {
                    standing == Standing.DIFFERS -> Theme.colours.wrongSheet
                    chosen -> Theme.colours.chosen
                    else -> Color.Transparent
                },
            ).then(
                when {
                    onClick == null -> Modifier
                    ticked != null -> Modifier.toggleable(ticked, role = Role.Checkbox) { onClick() }
                    else -> Modifier.selectable(selected = chosen, role = Role.Button, onClick = onClick)
                },
            ).touchable(38.dp)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (ticked != null) {
            Symbol(
                if (ticked) Icon.TICKED_BOX else Icon.BOX,
                if (ticked) Theme.colours.accent else Theme.colours.quiet,
                Modifier.padding(top = 2.dp),
                16.dp,
            )
        }
        if (date.isNotEmpty()) {
            Words(date, Modifier.width(78.sp.asDp()).padding(top = 2.dp), Theme.type.small, Theme.colours.quiet)
        }
        NameAndAmounts(
            Modifier.weight(1f),
            amounts = {
                amounts.forEachIndexed { index, amount ->
                    AmountText(amount, struck = struck)
                    amountFees.getOrNull(index)?.forEach {
                        Words("Fee $it", Modifier.padding(bottom = 3.dp), Theme.type.small, Theme.colours.quiet)
                    }
                }
                if (fees.isNotEmpty()) Fees(fees)
                if (note.isNotEmpty()) Words(note, style = Theme.type.small, color = Theme.colours.quiet)
            },
        ) {
            Words(
                name,
                style = Theme.type.name.copy(textDecoration = if (struck) TextDecoration.LineThrough else TextDecoration.None),
            )
            if (about.isNotEmpty()) Remark(about, standing = standing)
        }
        if (after.isNotEmpty()) {
            Words(after, Modifier.widthIn(min = 72.sp.asDp()), Theme.type.amount.copy(textAlign = TextAlign.End), Theme.colours.quiet)
        }
    }
}

/** Each fee is its own text: one text of them all is as wide as the row, and leaves the name no room. */
@Composable
private fun ColumnScope.Fees(fees: List<Figure>) {
    fees.singleOrNull()?.let {
        Words("Fee $it", style = Theme.type.small, color = Theme.colours.quiet)
        return
    }
    Words("Fees", Modifier.padding(top = 4.dp), Theme.type.small.copy(fontWeight = FontWeight.SemiBold), Theme.colours.quiet)
    fees.forEach { Words(it.toString(), style = Theme.type.small, color = Theme.colours.quiet) }
}

/** A line of words that leads somewhere, such as "3 of ours that are empty and unused". */
@Composable
fun LinkRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    says: String = "",
    writes: Boolean = false,
) {
    val choosable = offered(writes)
    Row(
        modifier
            .fillMaxWidth()
            .alpha(if (choosable) 1f else DISABLED_ALPHA)
            .clickable(enabled = choosable, role = Role.Button, onClick = onClick)
            .touchable(38.dp)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // In large type a phone has no room for both side by side, and what is said would leave the name none.
        if (largeType) {
            Column(Modifier.weight(1f)) {
                Words(text, style = Theme.type.name)
                if (says.isNotEmpty()) Words(says, style = Theme.type.small, color = Theme.colours.quiet)
            }
        } else {
            Words(text, Modifier.weight(1f), Theme.type.name)
            Words(says, style = Theme.type.small, color = Theme.colours.quiet)
        }
        Symbol(Icon.RIGHT, Theme.colours.quiet, size = 14.dp)
    }
}

/** The most of a pane that what is above its list takes, before it scrolls. */
private const val ABOVE_SHARE = 0.6f

/**
 * What stands over a list, such as its heading and filters. In large type it would take the whole pane, so it gets no
 * more than most of it, and scrolls.
 */
@Composable
fun AboveList(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier) {
        Column(
            Modifier.heightIn(max = maxHeight * ABOVE_SHARE).verticalScroll(rememberScrollState()),
            Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}
