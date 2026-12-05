@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ManualEntryDialogTest {
    // Not a PDF: the viewer says so inline, which is all this needs of it.
    private val notAPdf = "not a pdf".encodeToByteArray()

    private fun start(date: LocalDate? = LocalDate(2024, 6, 28)) =
        ManualEntryStart(
            kind = DocumentKind.PAYSLIP,
            payslip = blankPayslip("ACME WIDGETS LIMITED #4711", date),
            p60 = blankP60("ACME WIDGETS LIMITED #4711", 2024),
            employment = "ACME WIDGETS LIMITED #4711",
        )

    @Test
    fun `the form starts from the draft and saving hands back the typed lines`() {
        runMoneyManagerComposeUiTest {
            var saved: List<String>? = null
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = notAPdf,
                    start = start(),
                    payslips = emptyList(),
                    p60s = emptyList(),
                    onDismiss = {},
                    save = { saved = it },
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"))

            onNodeWithTag("payslip-employer").assertExists()
            onNodeWithTag("payslip-pay-day").assertExists()
            // Nothing is read as an amount until the zeros are replaced; the blank earning is valid, so it saves.
            onNodeWithTag("payslip-earning-amount").performTextReplacement("1000.00")
            onNodeWithTag("manual-entry-save").performClick()
            waitForIdle()

            val lines = checkNotNull(saved)
            assertTrue(lines.any { it.contains("Filled in by hand") && it.contains("28/06/2024") }, "lines $lines")
            assertTrue(lines.any { it.contains("1000.00") }, "lines $lines")
        }
    }

    @Test
    fun `an invalid form cannot be saved`() {
        runMoneyManagerComposeUiTest {
            var saved = false
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = notAPdf,
                    start = start(),
                    payslips = emptyList(),
                    p60s = emptyList(),
                    onDismiss = {},
                    save = { saved = true },
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"))
            onNodeWithTag("payslip-pay-day").performTextReplacement("not a date")
            onNodeWithTag("manual-entry-save").performClick()
            waitForIdle()
            assertEquals(false, saved)
        }
    }

    @Test
    fun `switching to P60 shows the P60 form`() {
        runMoneyManagerComposeUiTest {
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = notAPdf,
                    start = start(),
                    payslips = emptyList(),
                    p60s = emptyList(),
                    onDismiss = {},
                    save = {},
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-kind-p60"))
            onNodeWithTag("manual-entry-kind-p60").performClick()
            waitUntilAtLeastOneExists(hasTestTag("p60-tax-year"))
            onNodeWithTag("p60-employer").assertExists()
        }
    }

    @Test
    fun `a P60 is saved as its typed lines`() {
        runMoneyManagerComposeUiTest {
            var saved: List<String>? = null
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = notAPdf,
                    start = start(),
                    payslips = emptyList(),
                    p60s = emptyList(),
                    onDismiss = {},
                    save = { saved = it },
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-kind-p60"))
            onNodeWithTag("manual-entry-kind-p60").performClick()
            waitUntilAtLeastOneExists(hasTestTag("p60-tax-year"))
            onNodeWithTag("p60-tax-code").performTextReplacement("1257L")
            onNodeWithTag("manual-entry-save").performClick()
            waitForIdle()

            assertTrue(checkNotNull(saved).isNotEmpty())
        }
    }

    @Test
    fun `prefill with nothing known says so`() {
        runMoneyManagerComposeUiTest {
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = notAPdf,
                    start = start(),
                    payslips = emptyList(),
                    p60s = emptyList(),
                    onDismiss = {},
                    save = {},
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-prefill"))
            onNodeWithTag("manual-entry-prefill").performClick()
            waitUntilAtLeastOneExists(hasText("No payslips of", substring = true))
        }
    }

    @Test
    fun `a save that fails shows why and can be tried again`() {
        runMoneyManagerComposeUiTest {
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = notAPdf,
                    start = start(),
                    payslips = emptyList(),
                    p60s = emptyList(),
                    onDismiss = {},
                    save = { error("the strategy did not import it") },
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"))
            onNodeWithTag("manual-entry-save").performClick()
            waitUntilAtLeastOneExists(hasText("the strategy did not import it"))
            onNodeWithTag("manual-entry-save").assertIsEnabled()
        }
    }
}
