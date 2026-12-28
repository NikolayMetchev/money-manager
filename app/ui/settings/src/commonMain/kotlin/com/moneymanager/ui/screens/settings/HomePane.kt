package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.flow.Flow

@Composable
internal fun PaneScope.HomePane(
    pages: SetupPages,
    onWizard: (() -> Unit)?,
    deviceChanges: Flow<Any>,
) {
    val device by deviceChanges.collectAsState(Unit)
    val result by read(pages, device) { pages.home() }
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
