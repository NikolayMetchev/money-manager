@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.reconciliation.planPayslips
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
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
            onNodeWithTag("payslip-employer").performTextReplacement("1 not an employer")
            onNodeWithTag("manual-entry-save").performClick()
            waitForIdle()
            assertEquals(false, saved)
        }
    }

    @Test
    fun `a payslip read without earnings says why it cannot be saved until one is added`() {
        runMoneyManagerComposeUiTest {
            var saved: List<String>? = null
            val start = start()
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = notAPdf,
                    // What a payslip whose items the reading missed starts from: its gross pay and nothing under it.
                    start = ManualEntryStart(start.kind, start.payslip.copy(earnings = emptyList()), start.p60, start.employment),
                    payslips = emptyList(),
                    p60s = emptyList(),
                    onDismiss = {},
                    save = { saved = it },
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"))
            onNodeWithTag("payslip-employer").performTextReplacement("KBC INVESTMENTS LTD")
            onNodeWithTag("manual-entry-save").assertIsNotEnabled()
            onNodeWithTag("payslip-problems").assert(hasText("Add at least one earning.", substring = true))

            onNodeWithTag("payslip-earning-add").performClick()
            onNodeWithTag("payslip-earning-label").performTextReplacement("SALARY")
            onNodeWithTag("payslip-earning-amount").performTextReplacement("1000.00")
            onNodeWithTag("payslip-problems").assertDoesNotExist()
            onNodeWithTag("manual-entry-save").performClick()
            waitForIdle()

            val lines = checkNotNull(saved)
            assertTrue(lines.any { it.contains("KBC INVESTMENTS LTD") }, "lines $lines")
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

    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)

    private fun neighbour(
        date: LocalDate,
        line: PayslipLine,
        description: String,
        id: Long,
    ) = PayslipTransfer(
        transferId = TransferId(id),
        timestamp = date.atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
        description = description,
        sourceAccountId = AccountId(1),
        sourceAccountName = "",
        targetAccountId = AccountId(2),
        targetAccountName = "",
        amount = Money.fromDisplayValue(BigDecimal("3000.00"), gbp),
        employment = "OTHER LIMITED #99",
        line = line,
        period = "Month 2",
        excluded = line == PayslipLine.EARNING,
        observationCount = 2,
    )

    @Test
    fun `picking a known employment prefills the form from its payslips`() {
        runMoneyManagerComposeUiTest {
            val known =
                planPayslips(
                    listOf(
                        neighbour(LocalDate(2024, 5, 31), PayslipLine.EARNING, "Salary", 1),
                        neighbour(LocalDate(2024, 5, 31), PayslipLine.GROSS, "Gross pay", 2),
                        neighbour(LocalDate(2024, 5, 31), PayslipLine.NET, "Net pay", 3),
                    ),
                )
            setContent {
                ManualEntryDialog(
                    fileName = "scan.pdf",
                    pdfBytes = notAPdf,
                    start = start(),
                    payslips = known,
                    p60s = emptyList(),
                    onDismiss = {},
                    save = {},
                )
            }
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-employment"))
            onNodeWithTag("manual-entry-employment").performClick()
            onNodeWithText("OTHER LIMITED #99").performClick()
            waitUntilAtLeastOneExists(hasText("OTHER LIMITED"))
            onNodeWithTag("payslip-employer").assert(hasText("OTHER LIMITED"))
        }
    }

    @Test
    fun `prefilling a P60 with nothing known says so`() {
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
            onNodeWithTag("manual-entry-prefill").performClick()
            waitUntilAtLeastOneExists(hasText("No payslips or P60s of", substring = true))
        }
    }

    @Test
    fun `an edit starts the form from the document it edits`() {
        val initial = ManualEntryInitial(p60 = blankP60("ACME WIDGETS LIMITED #4711", 2023))

        val edited = start().withInitial(initial)

        assertEquals(DocumentKind.P60, edited.kind)
        assertEquals(2023, edited.p60.taxYear)
        assertEquals(start().kind, start().withInitial(null).kind)
    }
}
