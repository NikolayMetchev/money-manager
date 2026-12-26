package com.moneymanager.screens.checks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberFileSaver
import com.moneymanager.pages.checks.OwnCheck
import com.moneymanager.pages.checks.OwnCheckRef
import com.moneymanager.pages.checks.OwnFindings
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Words

/** Says at the top of Checks that the app's own check found something. */
@Composable
internal fun PaneScope.OwnNotice(found: OwnFindings) {
    Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
        Words("Something in this database isn't as it should be.")
        Words("${found.says.joinToString(" ")} Your files are all still here.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            TextAction(PageAction("Show them") { open(OwnCheckRef) })
            SaveReport(found.report)
        }
    }
}

@Composable
private fun SaveReport(report: String) {
    val saver = rememberFileSaver("text/plain") {}
    TextAction(PageAction("Save a report") { saver.launch("money-manager-check.txt", report) })
}

/** Each problem, with what it is about. */
@Composable
internal fun PaneScope.OwnCheckPane(check: OwnCheck) {
    val found by check.found.collectAsState()
    val problems = found?.problems.orEmpty()
    DetailPage("What the app's own check found", back = back) {
        items(problems.size, { "problem $it" }) { index ->
            val problem = problems[index]
            val ref = problem.ref
            ListRow(
                problem.kind,
                about = problem.about,
                chosen = ref != null && chosen == ref,
                onClick = ref?.let { { open(it) } },
            )
            Rule()
        }
    }
}
