@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists

/** Opens every tax year of the payslips list, which starts folded. */
internal fun ComposeUiTest.openTaxYears() {
    waitUntilAtLeastOneExists(hasTestTag("payslip-tax-year"))
    // Last first: opening a year only moves the headers below it, so the ones still to click stay where they are.
    onAllNodesWithTag("payslip-tax-year").fetchSemanticsNodes().indices.reversed().forEach { index ->
        onAllNodesWithTag("payslip-tax-year")[index].performClick()
    }
    waitForIdle()
}
