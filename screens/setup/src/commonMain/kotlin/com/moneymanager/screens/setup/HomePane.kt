package com.moneymanager.screens.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextAction

@Composable
internal fun PaneScope.HomePane(
    pages: SetupPages,
    onWizard: (() -> Unit)?,
) {
    val result by read(pages) { pages.home() }
    ReadContent(result) { rows ->
        PageColumn {
            PageHeading("Set-up")
            for ([ofDevice, half] in rows.groupBy { it.ofDevice }) {
                Section(if (ofDevice) "This device" else "This database") {
                    half.forEach { row ->
                        LinkRow(row.label, onClick = { open(row.ref) }, says = if (row.attention) "! ${row.says}" else row.says)
                    }
                }
            }
            onWizard?.let { run -> TextAction(PageAction("Run the wizard again", run = run, writes = true)) }
        }
    }
}
