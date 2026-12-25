package com.moneymanager.screens.why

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
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.why.History
import com.moneymanager.pages.why.HistoryLine
import com.moneymanager.screens.parts.FoldedPart
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** The History of a `DetailPage`: the latest changes, newest first, and how many there are before them. */
fun historyPart(
    history: History,
    asking: WhyAsking,
    openChange: (Long) -> Unit,
): FoldedPart =
    FoldedPart(if (history.lines.size == 1) "1 change" else "${history.lines.size} changes") {
        var all by rememberSaveable { mutableStateOf(false) }
        for (line in history.latest(if (all) history.lines.size else History.SHOWN)) Change(line, asking, openChange)
        val earlier = history.lines.size - History.SHOWN
        if (!all && earlier > 0) TextAction(PageAction("$earlier earlier") { all = true })
    }

@Composable
private fun Change(
    line: HistoryLine,
    asking: WhyAsking,
    openChange: (Long) -> Unit,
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
        if (line.whole.isNotEmpty()) AsItWas(line)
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
private fun AsItWas(line: HistoryLine) {
    var opened by rememberSaveable(line.change) { mutableStateOf(false) }
    TextAction(PageAction(if (opened) "Close" else "As it was") { opened = !opened })
    if (opened) {
        Column(Modifier.padding(start = 14.dp)) {
            for ([name, value] in line.whole) Words("$name  $value", style = Theme.type.small)
        }
    }
}
