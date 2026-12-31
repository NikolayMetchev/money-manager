package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.pay.NewPayslipRef
import com.moneymanager.presenter.pay.PayItem
import com.moneymanager.presenter.pay.PayJobItems
import com.moneymanager.presenter.pay.PayList
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.pay.PayYearItems
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

private enum class PayChoice(
    val label: String,
) {
    TO_CHECK("To check"),
    EVERYTHING("Everything"),
}

@Composable
internal fun PaneScope.PayListPane(pages: PayPages) {
    val result by readCached("imports.payslips.list", pages, people) { pages.list(people) }
    ReadContent(result) { list -> PayContent(list) }
}

@Composable
private fun PaneScope.PayContent(list: PayList) {
    var choice by rememberSaveable { mutableStateOf(PayChoice.TO_CHECK) }
    // Which folded lines were opened or closed, against how they start.
    var toggled by rememberSaveable { mutableStateOf(emptySet<String>()) }

    fun isOpen(
        key: String,
        starts: Boolean,
    ) = starts != (key in toggled)

    fun toggle(key: String) {
        toggled = if (key in toggled) toggled - key else toggled + key
    }
    LazyColumn(Modifier.padding(horizontal = 16.dp)) {
        item("title") { PageHeading("Pay", back = back) }
        if (list.empty) {
            item("empty") {
                Empty(
                    "No pay yet. The payslips and documents of a year that you add show here, with whether they add up.",
                    actions =
                        listOf(
                            PageAction("Add a payslip") { goTo(Place.SOURCES) },
                            PageAction("Fill one in", writes = true) { open(NewPayslipRef) },
                        ),
                )
            }
            return@LazyColumn
        }
        item("choice") {
            Choices(PayChoice.entries, choice, { choice = it }, {
                if (it == PayChoice.TO_CHECK) "${it.label} ${list.problems}" else it.label
            })
        }
        if (list.leftOut.isNotEmpty()) item("left out") { Remark(list.leftOut.joinToString(" ")) }
        if (list.unusable.isNotEmpty()) {
            item("unusable") {
                LinkRow(list.unusable, { goTo(Place.TO_DO) })
            }
        }
        if (choice == PayChoice.TO_CHECK && list.problems == 0) item("fine") { Remark("Nothing to check") }
        for (job in list.jobs) {
            jobPart(this@PayContent, job, choice, ::isOpen, ::toggle)
        }
        if (list.pensions.isNotEmpty()) {
            item("pensions") {
                Section("Pensions", Modifier.padding(top = 12.dp)) {
                    for (pension in list.pensions) {
                        ListRow(
                            pension.name,
                            amounts = pension.amounts,
                            chosen = chosen == pension.ref,
                            onClick = { open(pension.ref) },
                        )
                    }
                }
            }
        }
    }
}

private fun LazyListScope.jobPart(
    scope: PaneScope,
    job: PayJobItems,
    choice: PayChoice,
    isOpen: (String, Boolean) -> Boolean,
    toggle: (String) -> Unit,
) {
    // A job with nothing to check is a line, until it is asked for.
    val starts = choice == PayChoice.EVERYTHING || job.problems > 0
    val open = isOpen(job.key, starts)
    item(job.key) {
        Folded(job.title, open, { toggle(job.key) }, says = if (job.problems == 0) "✓" else job.problems.toString(), named = true) {}
    }
    if (!open) return
    for (year in job.years) yearPart(scope, year, choice, isOpen, toggle)
}

private fun LazyListScope.yearPart(
    scope: PaneScope,
    year: PayYearItems,
    choice: PayChoice,
    isOpen: (String, Boolean) -> Boolean,
    toggle: (String) -> Unit,
) {
    val starts = choice == PayChoice.EVERYTHING || year.problems > 0
    val open = isOpen(year.key, starts)
    item(year.key) { scope.YearHeading(year, open) { toggle(year.key) } }
    if (!open) return
    if (choice == PayChoice.EVERYTHING) {
        rows(scope, year.key, year.all)
        return
    }
    rows(scope, year.key, year.toCheck)
    if (year.agreeing.isEmpty()) return
    val key = "${year.key} agreeing"
    val folded = isOpen(key, false)
    item(key) {
        val count = year.agreeing.size
        Folded("$count that ${if (count == 1) "agrees" else "agree"}", folded, { toggle(key) }, named = true) {}
    }
    if (folded) rows(scope, key, year.agreeing)
}

private fun LazyListScope.rows(
    scope: PaneScope,
    key: String,
    items: List<PayItem>,
) {
    for ([index, row] in items.withIndex()) item("$key $index") { scope.PayRowLine(row) }
}
