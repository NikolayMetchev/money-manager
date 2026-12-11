@file:OptIn(ExperimentalTestApi::class)

package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.DpRect
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class PayslipFormLayoutTest {
    private val employment = "ACME WIDGETS LIMITED #4711"

    private fun ComposeUiTest.bounds(tag: String): DpRect =
        onAllNodesWithTag(tag).onLast().fetchSemanticsNode().let { node ->
            with(density) {
                val r = node.boundsInRoot
                DpRect(r.left.toDp(), r.top.toDp(), r.right.toDp(), r.bottom.toDp())
            }
        }

    // Typing a running total's name, letter by letter, never moves or resizes its row's fields.
    private fun ComposeUiTest.typeAndCheck() {
        onNodeWithTag("payslip-accumulation-add").performScrollTo().performClick()
        waitForIdle()
        onAllNodesWithTag("payslip-accumulation-label").onLast().performScrollTo()
        waitForIdle()
        val label = bounds("payslip-accumulation-label")
        val amount = bounds("payslip-accumulation-amount")
        "Gross Pay".forEach { c ->
            onAllNodesWithTag("payslip-accumulation-label").onLast().performTextInput(c.toString())
            waitForIdle()
            assertEquals(label, bounds("payslip-accumulation-label"), "label after typing '$c'")
            assertEquals(amount, bounds("payslip-accumulation-amount"), "amount after typing '$c'")
        }
    }

    @Test
    fun `typing a running total in the manual entry dialog keeps its row still`() {
        runMoneyManagerComposeUiTest {
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = "not a pdf".encodeToByteArray(),
                    start =
                        ManualEntryStart(
                            kind = DocumentKind.PAYSLIP,
                            payslip = blankPayslip(employment, LocalDate(2024, 6, 28)),
                            p60 = blankP60(employment, 2024),
                            employment = employment,
                        ),
                    payslips = emptyList(),
                    p60s = emptyList(),
                    onDismiss = {},
                    save = {},
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"))
            typeAndCheck()
        }
    }

    @Test
    fun `typing a running total in the fill in dialog keeps its row still`() {
        runMoneyManagerComposeUiTest {
            setContent {
                FillInPayslipDialog(
                    draft = blankPayslip(employment, LocalDate(2024, 6, 28)),
                    paid = null,
                    editing = false,
                    onDismiss = {},
                    onSave = {},
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            typeAndCheck()
        }
    }
}
