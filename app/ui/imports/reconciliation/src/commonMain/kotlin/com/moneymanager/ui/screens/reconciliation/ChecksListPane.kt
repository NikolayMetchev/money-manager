package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.checks.CheckLine
import com.moneymanager.presenter.checks.CheckPart
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.checks.UncheckedRef
import com.moneymanager.presenter.checks.headline
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope

private const val BALANCES = "Statement balances"
private const val COMPARISONS = "Comparisons"
private const val PAY = "Pay"

/** One line for each thing that was compared, those that don't agree first. Each kind appears once it is worked out. */
@Composable
internal fun PaneScope.ChecksListPane(
    pages: ChecksPages,
    ownCheck: OwnCheck?,
) {
    val own = ownCheck?.found?.collectAsState()?.value
    val balances by readCached("imports.reconciliation.balances", pages, people) { pages.balances(people) }
    val comparisons by readCached("imports.reconciliation.comparisons", pages, people) { pages.comparisons(people) }
    val totals by readCached("imports.reconciliation.totals", pages) { pages.totals() }
    var balancesOpen by rememberSaveable { mutableStateOf(false) }
    var comparisonsOpen by rememberSaveable { mutableStateOf(false) }
    var payOpen by rememberSaveable { mutableStateOf(false) }

    val unchecked = (balances as? PageRead.Ready)?.value?.unchecked ?: 0
    val parts =
        listOfNotNull(
            (balances as? PageRead.Ready)?.value?.part,
            (comparisons as? PageRead.Ready)?.value,
            (totals as? PageRead.Ready)?.value,
        )
    val waiting = listOf(balances, comparisons, totals).any { it == PageRead.Waiting }
    LazyColumn(Modifier.padding(horizontal = if (Theme.smallScreen) 20.dp else 24.dp)) {
        item("heading") {
            val facts = if (waiting) emptyList() else listOf(headline(parts))
            PageHeading("Checks", facts = facts, back = back)
        }
        own?.let { found -> item("own check") { OwnNotice(found) } }
        if (!waiting && parts.all { it.lines.isEmpty() } && unchecked == 0) {
            item("nothing") {
                Empty(
                    "Nothing states a balance yet, and there is no comparison. A statement that reads balances gives the " +
                        "first, and an export of a program such as Koinly the second.",
                )
            }
        }
        section(this@ChecksListPane, BALANCES, balances.map { it.part }, balancesOpen) { balancesOpen = it }
        if (unchecked > 0) {
            item("unchecked") {
                val words = if (unchecked == 1) "1 account has" else "$unchecked accounts have"
                LinkRow("$words nothing to check", { open(UncheckedRef) })
            }
        }
        section(this@ChecksListPane, COMPARISONS, comparisons, comparisonsOpen) { comparisonsOpen = it }
        section(this@ChecksListPane, PAY, totals, payOpen) { payOpen = it }
    }
}

private fun <T, R> PageRead<T>.map(change: (T) -> R): PageRead<R> =
    when (this) {
        PageRead.Waiting -> PageRead.Waiting
        is PageRead.Failed -> this
        is PageRead.Ready -> PageRead.Ready(change(value))
    }

private fun LazyListScope.section(
    scope: PaneScope,
    title: String,
    read: PageRead<CheckPart>,
    open: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    if (read is PageRead.Ready && read.value.lines.isEmpty()) return
    item("title $title") { Section(title, Modifier.padding(top = 14.dp)) {} }
    when (read) {
        PageRead.Waiting -> {
            item("loading $title") { Loading(what = "Comparing") }
        }

        is PageRead.Failed -> {
            item("failed $title") { Problem(read.reason) }
        }

        is PageRead.Ready -> {
            val differing = read.value.differing
            items(differing.size, { "$title ${differing[it].title} $it" }) { scope.Line(differing[it]) }
            val agreeing = read.value.agreeing
            if (agreeing.isNotEmpty()) {
                item("agree $title") {
                    val words = if (agreeing.size == 1) "1 agrees" else "${agreeing.size} agree"
                    Folded(words, open, onToggle, named = true) { agreeing.forEach { scope.Line(it) } }
                }
            }
        }
    }
}

@Composable
private fun PaneScope.Line(line: CheckLine) {
    val ref = line.ref
    ListRow(
        line.title,
        about = line.about,
        standing = if (line.agrees) null else Standing.DIFFERS,
        note = line.says,
        chosen = ref != null && chosen == ref,
        onClick = ref?.let { { open(it) } },
    )
}
