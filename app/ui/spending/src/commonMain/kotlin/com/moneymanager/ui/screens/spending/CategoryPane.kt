package com.moneymanager.ui.screens.spending

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.spending.CategoryModel
import com.moneymanager.presenter.spending.Period
import com.moneymanager.presenter.spending.SpendingPages
import com.moneymanager.presenter.transactions.TransactionListRef
import com.moneymanager.ui.components.Answer
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.datetime.LocalDate

@Composable
internal fun PaneScope.CategoryPane(
    pages: SpendingPages,
    state: SpendingState,
    category: Long,
    day: LocalDate?,
) {
    // Opened from a payment, it starts on the month of it. Another period that is chosen then stays.
    var moved by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (day != null && !moved) {
            state.period = Period.month(day)
            moved = true
        }
    }
    val started by readCached("spending.start", pages) { pages.start() }
    val period = state.period ?: (started as? PageRead.Ready)?.value
    if (period == null) {
        ReadContent(started) {}
        return
    }
    val result by readCached("spending.category", pages, category, period, state.currency, people) {
        pages.category(category, period, state.currency, people)
    }
    ReadContent(result) { model ->
        PageColumn(Modifier.fillMaxWidth()) {
            if (model == null) {
                PageHeading("This category was removed", back = back)
            } else {
                CategoryContent(state, model)
            }
        }
    }
}

@Composable
private fun PaneScope.CategoryContent(
    state: SpendingState,
    model: CategoryModel,
) {
    PageHeading(model.name, facts = listOf(model.soFar ?: model.period.title), back = back)
    val amount = model.amount
    if (amount == null) {
        Empty(model.changeWords)
        return
    }
    Answer(listOf(amount), about = model.changeWords)
    model.chart?.let { chart ->
        if (Theme.smallScreen) {
            var open by rememberSaveable { mutableStateOf(false) }
            Folded("Month by month", open, { open = it }, named = true) { ColumnChart(state, chart) }
        } else {
            ColumnChart(state, chart)
        }
    }
    model.usually?.let { Remark("Usually $it") }
    if (model.smaller.isNotEmpty()) {
        Section("Smaller categories") { CategoryTree(model.smaller) }
    }
    Section("Who was paid") {
        for (row in model.paid) {
            val ref = TransactionListRef(row.filter)
            ListRow(
                row.name,
                about = row.about,
                amounts = listOf(row.amount),
                chosen = chosen == ref,
                onClick = { open(ref) },
            )
            Rule()
        }
        if (model.paid.isEmpty()) Words("Nobody, in this period", Modifier.padding(vertical = 8.dp), color = Theme.colours.quiet)
    }
    LinkRow("Every payment (${model.payments})", { open(TransactionListRef(model.every)) })
}
