package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.pay.PayItem
import com.moneymanager.presenter.pay.PayYearItems
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.foundation.PaneScope

/** A year's line: it folds its rows, and opens the year's own page. */
@Composable
internal fun PaneScope.YearHeading(
    year: PayYearItems,
    open: Boolean,
    toggle: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Folded(
            year.title,
            open,
            { toggle() },
            Modifier.weight(1f).padding(start = 12.dp),
            says = if (year.problems == 0) "✓" else year.problems.toString(),
            named = true,
        ) {}
        TextAction(PageAction("The year") { open(year.ref) })
    }
}

@Composable
internal fun PaneScope.PayRowLine(row: PayItem) {
    ListRow(
        row.date.ifEmpty { row.name },
        Modifier.padding(start = 24.dp),
        about = if (row.date.isEmpty()) "" else row.name,
        standing = if (row.problem.isEmpty()) null else Standing.DIFFERS,
        amounts = listOfNotNull(row.amount),
        note = row.problem,
        chosen = chosen == row.ref,
        onClick = { open(row.ref) },
    )
}
