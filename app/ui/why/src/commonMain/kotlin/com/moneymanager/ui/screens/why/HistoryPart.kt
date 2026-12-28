package com.moneymanager.ui.screens.why

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.why.History
import com.moneymanager.presenter.why.HistoryLine
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.ui.components.FoldedPart
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words

/**
 * The History of a `DetailPage`: the latest changes, newest first, and how many there are before them. With [unfolded]
 * it starts open, with that change and the payment as it was then in sight.
 */
fun historyPart(
    history: History,
    asking: WhyAsking,
    openChange: (Long) -> Unit,
    unfolded: Long? = null,
    openSource: ((SourcePlaceRef) -> Unit)? = null,
): FoldedPart =
    FoldedPart(
        if (history.lines.size == 1) "1 change" else "${history.lines.size} changes",
        open = history.lines.any { it.change == unfolded },
    ) {
        var all by rememberSaveable { mutableStateOf(history.lines.indexOfFirst { it.change == unfolded } >= History.SHOWN) }
        for (line in history.latest(if (all) history.lines.size else History.SHOWN)) {
            Change(line, asking, openChange, line.change == unfolded, openSource)
        }
        val earlier = history.lines.size - History.SHOWN
        if (!all && earlier > 0) TextAction(PageAction("$earlier earlier") { all = true })
    }

@Composable
private fun Change(
    line: HistoryLine,
    asking: WhyAsking,
    openChange: (Long) -> Unit,
    unfolded: Boolean,
    openSource: ((SourcePlaceRef) -> Unit)?,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            Modifier.clickable(role = Role.Button) { openChange(line.change) },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Words(line.title, Modifier.weight(1f), Theme.type.name)
            Words(line.at, style = Theme.type.small, color = Theme.colours.quiet)
        }
        Words(line.device, style = Theme.type.small, color = Theme.colours.quiet)
        for (difference in line.differences) Words(difference, style = Theme.type.small)
        for (copy in line.copied) {
            if (openSource == null) {
                Words(copy.says, style = Theme.type.small)
            } else {
                TextAction(PageAction(copy.says) { openSource(copy.place) })
            }
        }
        if (line.whole.isNotEmpty()) AsItWas(line, unfolded)
        val undo = line.undo
        if (undo != null) {
            TextAction(PageAction("Undo", !asking.busy, writes = true) { asking.ask(undo) })
        } else {
            Words(line.whyNot, style = Theme.type.small, color = Theme.colours.quiet)
        }
    }
}

/** The whole payment as it was at that entry. */
@Composable
private fun AsItWas(
    line: HistoryLine,
    unfolded: Boolean,
) {
    var opened by rememberSaveable(line.change) { mutableStateOf(unfolded) }
    TextAction(PageAction(if (opened) "Close" else "As it was") { opened = !opened })
    if (opened) {
        Column(Modifier.padding(start = 14.dp)) {
            for ([name, value] in line.whole) Words("$name  $value", style = Theme.type.small)
        }
    }
}
