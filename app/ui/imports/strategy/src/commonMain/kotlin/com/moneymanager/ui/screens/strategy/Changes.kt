package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.DifferenceKind
import com.moneymanager.csvimporter.ReadingDifference
import com.moneymanager.presenter.strategy.ChangesView
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.RowFilter
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.Rule

private val TALLEST_CHANGES = 180.dp

/** What differs from the saved strategy, one line for those that are alike, those that lose something first. */
@Composable
internal fun Changes(
    changes: ChangesView,
    session: EditorSession,
) {
    Column(Modifier.heightIn(max = TALLEST_CHANGES).verticalScroll(rememberScrollState())) {
        for (difference in changes.differences) {
            LinkRow(
                difference.inWords(),
                onClick = {
                    session.filter(RowFilter.CHANGED)
                    session.chooseRow(difference.rows.first())
                },
                says =
                    "Row ${difference.rows.first().row + 1}" +
                        if (difference.rows.size >
                            1
                        ) {
                            " and ${difference.rows.size - 1} more"
                        } else {
                            ""
                        },
            )
            Rule()
        }
    }
}

private fun ReadingDifference.inWords(): String {
    val many = rows.size
    val s = if (many == 1) "" else "s"
    return when (kind) {
        DifferenceKind.UNREADABLE -> "$many row$s can't be read: $after"
        DifferenceKind.DISAPPEARED -> "$many record$s gone: $before"
        DifferenceKind.APPEARED -> "$many new record$s: $after"
        DifferenceKind.CHANGED -> "$many × $part   ${before.ifEmpty { "nothing" }} → ${after.ifEmpty { "nothing" }}"
    }
}
