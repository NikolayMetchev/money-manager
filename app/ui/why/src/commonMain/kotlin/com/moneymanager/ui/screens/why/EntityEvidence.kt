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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.why.FactSource
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.ui.components.FoldedPart
import com.moneymanager.ui.components.Icon
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Symbol
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.touchable
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope

/** How many sources of one fact are listed before the rest are asked for. */
private const val SOURCES_SHOWN = 10

/** What the pages of accounts, people and assets take from Why and History. */
class EntityEvidence(
    private val pages: WhyPages,
) {
    /** The History of an account, a person or an asset, to hand to its page. Null until it has been read. */
    @Composable
    fun PaneScope.historyOf(entity: Long): FoldedPart? {
        val result by readCached("why.entityHistory", pages, entity) { pages.entityHistory(entity) }
        val asking = rememberWhyAsking(pages, null)
        val history = (result as? PageRead.Ready)?.value ?: return null
        return historyPart(history, asking, { open(ChangeRef(it)) }).takeIf { history.lines.isNotEmpty() }
    }
}

/**
 * A name, a number or an owner with who says it. It opens in place to the sources that do, each of which opens at the
 * place. One that nobody's source says, as what a person decided, doesn't open.
 */
@Composable
fun PaneScope.SaidRow(
    value: String,
    about: String,
    sources: List<FactSource>,
) {
    var opened by rememberSaveable(value, about) { mutableStateOf(false) }
    var shown by rememberSaveable(value, about) { mutableStateOf(SOURCES_SHOWN) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = sources.isNotEmpty(), role = Role.Button, onClickLabel = if (opened) "Close" else "Why") {
                    opened = !opened
                }.touchable(36.dp)
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sources.isNotEmpty()) Symbol(if (opened) Icon.DOWN else Icon.RIGHT, Theme.colours.quiet, size = 14.dp)
            Column(Modifier.weight(1f)) {
                Words(value, style = Theme.type.name)
                if (about.isNotEmpty()) Words(about, style = Theme.type.small, color = Theme.colours.quiet)
            }
        }
        if (opened) {
            Column(Modifier.padding(start = 22.dp, bottom = 6.dp)) {
                for (source in sources.take(shown)) {
                    val ref = source.ref
                    if (ref != null) {
                        LinkRow(source.name, { open(ref) }, says = source.says)
                    } else {
                        Words("${source.name}, ${source.says}", Modifier.padding(vertical = 4.dp), Theme.type.small)
                    }
                }
                if (sources.size > shown) {
                    LinkRow("${sources.size - shown} more", { shown = sources.size })
                }
            }
        }
        Rule()
    }
}
