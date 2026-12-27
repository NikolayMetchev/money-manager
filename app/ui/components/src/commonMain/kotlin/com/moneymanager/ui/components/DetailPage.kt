package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.parts.worstFirst

/**
 * A page about one thing: what it is, the answer, the verdict, the details, why, and history, in that order. A page
 * leaves out what it has no use for. The verdict's lines are shown worst first.
 *
 * The [details] are items of the page's own list, so that a long one is read and drawn only as far as it is scrolled.
 * A thing that is gone is shown the same way: a verdict line says when and why, with the history.
 */
@Composable
fun DetailPage(
    title: String,
    modifier: Modifier = Modifier,
    facts: List<String> = emptyList(),
    actions: List<PageAction> = emptyList(),
    back: PageAction? = null,
    answer: (@Composable ColumnScope.() -> Unit)? = null,
    verdict: List<VerdictLine> = emptyList(),
    why: FoldedPart? = null,
    history: FoldedPart? = null,
    state: LazyListState = rememberLazyListState(),
    details: LazyListScope.() -> Unit = {},
) {
    val small = Theme.smallScreen
    val apart = if (small) 16.dp else 14.dp
    LazyColumn(
        modifier,
        state = state,
        contentPadding =
            PaddingValues(horizontal = if (small) 20.dp else 36.dp, vertical = if (small) 8.dp else 12.dp),
    ) {
        item("what it is") {
            PageHeading(title, Modifier.padding(bottom = apart), facts, actions, back)
        }
        if (answer != null) {
            item("answer") { Part(apart, answer) }
        }
        val lines = verdict.worstFirst()
        if (lines.isNotEmpty()) {
            item("verdict") {
                Part(apart) {
                    for (line in lines) {
                        Verdict(line.standing, line.says, Modifier.padding(bottom = 6.dp), line.reason, line.actions)
                    }
                }
            }
        }
        details()
        if (why != null) item("why") { Fold("Why", title, why, Modifier.padding(top = apart)) }
        if (history != null) item("history") { Fold("History", title, history, Modifier) }
    }
}

@Composable
private fun Part(
    apart: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.padding(bottom = apart), content = content)
}

@Composable
private fun Fold(
    name: String,
    thing: String,
    part: FoldedPart,
    modifier: Modifier,
) {
    var opened by rememberSaveable(thing) { mutableStateOf(part.open) }
    Folded(name, opened, { opened = it }, modifier, part.says, content = part.content)
}
