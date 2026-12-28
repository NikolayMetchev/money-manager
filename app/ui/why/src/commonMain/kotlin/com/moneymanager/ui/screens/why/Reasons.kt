package com.moneymanager.ui.screens.why

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.why.FactPart
import com.moneymanager.presenter.why.RecordLine
import com.moneymanager.presenter.why.Support
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Icon
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Symbol
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.touchable

private const val PART = 10

/**
 * A fact of a page that opens its reasons in place. Closed, it shows its [name] and [figure] or value, and what it
 * rests on if that is not what everything on the page does. [onSource] opens the source of a record at the place.
 * [onName] leads to what the name names, such as an account, while the rest of the line opens the reasons.
 */
@Composable
fun FactReasons(
    fact: FactPart,
    open: Boolean,
    onToggle: () -> Unit,
    asking: WhyAsking,
    modifier: Modifier = Modifier,
    name: String = fact.name,
    figure: Figure? = null,
    onSource: ((RecordLine) -> Unit)? = null,
    under: List<Pair<String, Figure>> = emptyList(),
    onName: (() -> Unit)? = null,
    date: String = "",
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Why", onClick = onToggle)
                .touchable(40.dp)
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(if (open) Icon.DOWN else Icon.RIGHT, Theme.colours.quiet, size = 14.dp)
            Column(Modifier.weight(1f)) {
                if (onName == null) {
                    Words(name, style = Theme.type.name)
                } else {
                    Box(
                        Modifier.clickable(role = Role.Button, onClickLabel = "Open the account", onClick = onName).touchable(30.dp),
                        Alignment.CenterStart,
                    ) {
                        Words(name, style = Theme.type.name, color = Theme.colours.accent)
                    }
                }
                if (date.isNotEmpty()) Words(date, style = Theme.type.small, color = Theme.colours.quiet)
                if (under.isNotEmpty()) {
                    Words(under.joinToString { "${it.first} ${it.second.number}" }, style = Theme.type.small, color = Theme.colours.quiet)
                }
                if (fact.rests.isNotEmpty()) Words(fact.rests, style = Theme.type.small, color = Theme.colours.quiet)
                for (newer in fact.newer) Words(newer, style = Theme.type.small, color = Theme.colours.accent)
            }
            if (figure != null) {
                AmountText(figure)
            } else {
                Box(Modifier.weight(1f), Alignment.CenterEnd) { Words(fact.value) }
            }
        }
        if (open) {
            Column(Modifier.padding(start = 22.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fact.supports.isEmpty()) {
                    Words("No record states it", style = Theme.type.small, color = Theme.colours.quiet)
                }
                Parts(fact.supports) { SupportLines(it, asking, onSource) }
                fact.withdraw?.let { withdraw ->
                    TextAction(PageAction("Take back what you decided", !asking.busy, writes = true) { asking.ask(withdraw) })
                }
                if (asking.busy) Words("Working it out...", style = Theme.type.small, color = Theme.colours.quiet)
            }
        }
        Rule()
    }
}

@Composable
private fun SupportLines(
    support: Support,
    asking: WhyAsking,
    onSource: ((RecordLine) -> Unit)?,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (support.joined.isNotEmpty()) Words(support.joined, style = Theme.type.small, color = Theme.colours.quiet)
        val first = support.records.first()
        Line("${if (support.used) "●" else "○"} ${support.title}", support.says, first, onSource.takeIf { support.records.size == 1 })
        Words(support.note, style = Theme.type.small, color = Theme.colours.quiet)
        if (support.records.size > 1) {
            Parts(support.records) { record -> Line("${record.source}, \"${record.description}\"", "", record, onSource) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            support.useThis?.let { use -> TextAction(PageAction("Use this", !asking.busy, writes = true) { asking.ask(use) }) }
            support.notTheSame?.let { apart ->
                TextAction(PageAction("Not the same payment", !asking.busy, writes = true) { asking.ask(apart) })
            }
        }
    }
}

/** A long list is read in parts: the first [PART], and then the rest. */
@Composable
private fun <T> Parts(
    all: List<T>,
    one: @Composable (T) -> Unit,
) {
    var shown by rememberSaveable { mutableStateOf(PART) }
    for (item in all.take(shown)) one(item)
    val more = all.size - shown
    if (more > 0) TextAction(PageAction("$more more") { shown = all.size })
}

/** A record, which leads to its source where it has a place in one. */
@Composable
private fun Line(
    what: String,
    says: String,
    record: RecordLine,
    onSource: ((RecordLine) -> Unit)?,
) {
    val leads = onSource != null && record.line != null
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = leads, role = Role.Button, onClickLabel = "Open the source") { onSource?.invoke(record) }
            .touchable(30.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(what, Modifier.weight(1f), color = if (leads) Theme.colours.accent else Theme.colours.ink)
        if (says.isNotEmpty()) Box(Modifier.weight(1f), Alignment.CenterEnd) { Words(says) }
        if (leads) Symbol(Icon.RIGHT, Theme.colours.quiet, size = 14.dp)
    }
}
