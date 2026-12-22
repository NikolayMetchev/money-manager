@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PayslipsScreenTest {
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val employer = AccountId(1)
    private val payroll = AccountId(2)
    private val hmrc = AccountId(3)
    private val bank = AccountId(4)
    private var nextId = 1L

    private fun line(
        date: LocalDate,
        period: String,
        line: PayslipLine,
        description: String,
        amount: String,
    ) = PayslipTransfer(
        transferId = TransferId(nextId++),
        timestamp = date.atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
        description = description,
        sourceAccountId = if (line == PayslipLine.GROSS || line == PayslipLine.EARNING) employer else payroll,
        sourceAccountName = "",
        targetAccountId =
            when (line) {
                PayslipLine.GROSS, PayslipLine.EARNING, PayslipLine.GROSS_TAXABLE -> payroll
                PayslipLine.DEDUCTION, PayslipLine.EMPLOYER_CONTRIBUTION -> hmrc
                PayslipLine.NET -> bank
                else -> payroll
            },
        targetAccountName = "",
        amount = Money.fromDisplayValue(BigDecimal(amount), gbp),
        employment = "ACME WIDGETS LIMITED #4711",
        line = line,
        period = period,
        excluded = line == PayslipLine.EARNING,
        observationCount = if (line == PayslipLine.NET) 2 else 1,
    )

    private fun payslip(
        date: LocalDate,
        period: String,
    ) = listOf(
        line(date, period, PayslipLine.EARNING, "Salary", "1000.00"),
        line(date, period, PayslipLine.GROSS, "Gross pay", "1000.00"),
        line(date, period, PayslipLine.DEDUCTION, "Tax", "200.00"),
        line(date, period, PayslipLine.NET, "Net pay", "800.00"),
    )

    @Test
    fun `a running total that stops adding up is shown on its payslip and in the tax year grid`() {
        runMoneyManagerComposeUiTest {
            fun month(
                date: LocalDate,
                period: String,
                taxToDate: String,
            ) = payslip(date, period) + line(date, period, PayslipLine.ACCUMULATED_DEDUCTION, "Year to date Tax", taxToDate)
            val transfers =
                month(LocalDate(2024, 4, 26), "Month 1", "200.00") + month(LocalDate(2024, 5, 31), "Month 2", "500.00")
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(transactionRepository = repository, onOpenTransfer = { _, _ -> }, onOpenSource = {}, onFillIn = {})
                }
            }
            openTaxYears()

            waitUntilAtLeastOneExists(hasText("Running totals differ"))
            onNodeWithText("Running totals differ").performClick()
            onNodeWithTag("payslip-running-total-break").assertExists()
            onNodeWithTag("payslip-running-total-problem").assertExists()
            onNodeWithTag("payslip-running-totals-year").performClick()
            onNodeWithTag("payslip-running-totals-grid").assertExists()
            assertEquals(1, onAllNodesWithTag("payslip-grid-break", useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `the mouse wheel scrolls a long year of running totals`() {
        runMoneyManagerComposeUiTest {
            val transfers =
                (1..12).flatMap { month ->
                    val date =
                        LocalDate(2024, if (month <= 9) month + 3 else month - 9, 25).let {
                            if (month > 9) LocalDate(2025, it.month, 25) else it
                        }
                    payslip(date, "Month $month") +
                        line(date, "Month $month", PayslipLine.ACCUMULATED_DEDUCTION, "Year to date Tax", "${month * 200}.00")
                }
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(transactionRepository = repository, onOpenTransfer = { _, _ -> }, onOpenSource = {}, onFillIn = {})
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslip-running-totals-year"))
            onNodeWithTag("payslip-running-totals-year").performClick()
            val grid = onNodeWithTag("payslip-running-totals-grid")
            val before = grid.fetchSemanticsNode().positionInRoot.y
            grid.performMouseInput {
                moveTo(Offset(200f, 100f))
                scroll(10f)
            }
            waitForIdle()
            val after = grid.fetchSemanticsNode().positionInRoot.y
            assertTrue(after < before, "did not scroll: $before then $after")
        }
    }

    @Test
    fun `a missing week is flagged and filled in from the payslip before it`() {
        runMoneyManagerComposeUiTest {
            // Weekly pay (Weeks 12 and 13 are a week apart), so Week 11 is missing.
            val transfers =
                payslip(LocalDate(2024, 6, 14), "Week 10") +
                    payslip(LocalDate(2024, 6, 28), "Week 12") +
                    payslip(LocalDate(2024, 7, 5), "Week 13")
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            val saved = mutableListOf<ManualPayslip>()
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = { saved += it },
                    )
                }
            }
            openTaxYears()

            waitUntilAtLeastOneExists(hasText("Missing payslip"))
            onNode(hasTestTag("payslip-employment") and hasText("ACME WIDGETS LIMITED") and hasText("1 to check")).assertExists()
            onNodeWithText("Missing payslip").performClick()
            onNodeWithTag("payslip-fill-in").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            assertEquals(1, onAllNodesWithTag("payslip-earning-label").fetchSemanticsNodes().size)
            onNodeWithTag("payslip-save").performClick()
            waitUntil { saved.isNotEmpty() }

            assertEquals(
                ManualPayslip(
                    employer = "ACME WIDGETS LIMITED",
                    employeeNumber = "4711",
                    payDate = LocalDate(2024, 6, 21),
                    periodKind = "Week",
                    periodNumber = 11,
                    earnings = listOf(ManualItem("Salary", BigDecimal("1000.00"))),
                    deductions = listOf(ManualItem("Tax", BigDecimal("200.00"))),
                ),
                saved.single(),
            )
        }
    }

    @Test
    fun `a refund joins the gross pay in where the pay went so the shares add up`() {
        runMoneyManagerComposeUiTest {
            val date = LocalDate(2024, 6, 14)
            // 1000 gross + a 200 tax refund pays out 900 net and 300 tax: shares of 1200, not of 1000 (90% and 30%).
            val transfers =
                listOf(
                    line(date, "Week 10", PayslipLine.EARNING, "Salary", "1000.00"),
                    line(date, "Week 10", PayslipLine.GROSS, "Gross pay", "1000.00"),
                    line(date, "Week 10", PayslipLine.DEDUCTION, "Tax", "300.00"),
                    line(date, "Week 10", PayslipLine.DEDUCTION, "Tax refund", "200.00")
                        .copy(sourceAccountId = hmrc, targetAccountId = payroll),
                    line(date, "Week 10", PayslipLine.NET, "Net pay", "900.00"),
                )
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                    )
                }
            }

            waitUntilAtLeastOneExists(hasText("WHERE THE GROSS PAY AND REFUNDS WENT"))
            onNodeWithText("75%").assertExists()
            onNodeWithText("25%").assertExists()
        }
    }

    @Test
    fun `employer contributions are listed apart from the pay`() {
        runMoneyManagerComposeUiTest {
            val date = LocalDate(2024, 6, 14)
            val transfers =
                listOf(
                    line(date, "Week 10", PayslipLine.EARNING, "Salary", "1000.00"),
                    line(date, "Week 10", PayslipLine.GROSS, "Gross pay", "1000.00"),
                    line(date, "Week 10", PayslipLine.DEDUCTION, "Tax", "300.00"),
                    line(date, "Week 10", PayslipLine.EMPLOYER_CONTRIBUTION, "ER-Royal London Employer", "50.00"),
                    line(date, "Week 10", PayslipLine.NET, "Net pay", "700.00"),
                )
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                    )
                }
            }

            waitUntilAtLeastOneExists(hasText("ER-Royal London Employer"))
            onNodeWithText("Employer contributions").assertExists()
        }
    }

    @Test
    fun `matched payslips fold away until every payslip is asked for`() {
        runMoneyManagerComposeUiTest {
            // Week 11 is missing. Weeks 10 and 12 fold into one row; Week 13 is selected, so it stays.
            val transfers =
                payslip(LocalDate(2024, 6, 14), "Week 10") +
                    payslip(LocalDate(2024, 6, 28), "Week 12") +
                    payslip(LocalDate(2024, 7, 5), "Week 13")
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                    )
                }
            }
            openTaxYears()

            waitUntilAtLeastOneExists(hasTestTag("payslip-settled-fold"))
            assertEquals(1, onAllNodesWithTag("payslip-settled-fold").fetchSemanticsNodes().size)
            assertEquals(2, onAllNodesWithTag("payslip-row").fetchSemanticsNodes().size)

            onAllNodesWithTag("payslip-settled-fold")[0].performClick()
            waitForIdle()
            assertEquals(4, onAllNodesWithTag("payslip-row").fetchSemanticsNodes().size)

            onNodeWithTag("payslips-filter-all").performClick()
            waitForIdle()
            assertEquals(0, onAllNodesWithTag("payslip-settled-fold").fetchSemanticsNodes().size)
            assertEquals(4, onAllNodesWithTag("payslip-row").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `a salary payment with no payslip is filled in on its pay day`() {
        runMoneyManagerComposeUiTest {
            val transfers = payslip(LocalDate(2024, 6, 14), "Week 10") + payslip(LocalDate(2024, 6, 28), "Week 12")
            val payment =
                Transfer(
                    id = TransferId(999),
                    timestamp = LocalDate(2024, 7, 12).atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
                    description = "ACME WIDGETS",
                    sourceAccountId = employer,
                    targetAccountId = bank,
                    amount = Money.fromDisplayValue(BigDecimal("850.00"), gbp),
                )
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(listOf(payment))
                }
            val saved = mutableListOf<ManualPayslip>()
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = { saved += it },
                    )
                }
            }
            openTaxYears()

            waitUntilAtLeastOneExists(hasText("with no payslip", substring = true))
            onNodeWithText("with no payslip", substring = true).performClick()
            onNodeWithTag("payslip-fill-in").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-paid"))
            onNodeWithTag("payslip-save").performClick()
            waitUntil { saved.isNotEmpty() }

            assertEquals(LocalDate(2024, 7, 12), saved.single().payDate)
            assertEquals(14, saved.single().periodNumber)
        }
    }

    @Test
    fun `a payslip with no net pay line shares its row with the bank payment of its day`() {
        runMoneyManagerComposeUiTest {
            val transfers = payslip(LocalDate(2024, 6, 28), "Week 12").filter { it.line != PayslipLine.NET }
            val payment =
                Transfer(
                    id = TransferId(999),
                    timestamp = LocalDate(2024, 6, 28).atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
                    description = "ACME WIDGETS",
                    sourceAccountId = employer,
                    targetAccountId = bank,
                    amount = Money.fromDisplayValue(BigDecimal("790.00"), gbp),
                )
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(listOf(payment))
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(transactionRepository = repository, onOpenTransfer = { _, _ -> }, onOpenSource = {}, onFillIn = {})
                }
            }

            waitUntilAtLeastOneExists(hasText("the bank received", substring = true))
            assertEquals(0, onAllNodesWithText("with no payslip", substring = true).fetchSemanticsNodes().size)
            waitUntilAtLeastOneExists(hasText("the bank received", substring = true))
        }
    }

    @Test
    fun `a bank payment that disagrees with the net pay is one payslip with a mismatch`() {
        runMoneyManagerComposeUiTest {
            val transfers =
                payslip(LocalDate(2024, 6, 28), "Week 12").map { if (it.line == PayslipLine.NET) it.copy(observationCount = 1) else it }
            val payment =
                Transfer(
                    id = TransferId(999),
                    timestamp = LocalDate(2024, 6, 28).atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
                    description = "ACME WIDGETS",
                    sourceAccountId = employer,
                    targetAccountId = bank,
                    amount = Money.fromDisplayValue(BigDecimal("790.00"), gbp),
                )
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(listOf(payment))
                }
            val opened = mutableListOf<Pair<AccountId, TransferId>>()
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { account, transfer -> opened += account to transfer },
                        onOpenSource = {},
                        onFillIn = {},
                    )
                }
            }
            openTaxYears()

            waitUntilAtLeastOneExists(hasText("Net pay mismatch", substring = true))
            assertEquals(0, onAllNodesWithText("with no payslip", substring = true).fetchSemanticsNodes().size)
            onNodeWithText("Net pay mismatch", substring = true).performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-open-payment"))
            onNodeWithTag("payslip-open-payment").performScrollTo().performClick()
            waitForIdle()

            assertEquals(listOf(bank to TransferId(999)), opened)
        }
    }

    @Test
    fun `a mismatch says by how much and the edit form follows it as the payslip changes`() {
        runMoneyManagerComposeUiTest {
            val transfers =
                payslip(LocalDate(2024, 6, 28), "Week 12").map { if (it.line == PayslipLine.NET) it.copy(observationCount = 1) else it }
            val payment =
                Transfer(
                    id = TransferId(999),
                    timestamp = LocalDate(2024, 6, 28).atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
                    description = "ACME WIDGETS",
                    sourceAccountId = employer,
                    targetAccountId = bank,
                    amount = Money.fromDisplayValue(BigDecimal("790.00"), gbp),
                )
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(transfers)
                    every { getTransactionsByAccount(any()) } returns flowOf(listOf(payment))
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                    )
                }
            }
            openTaxYears()

            waitUntilAtLeastOneExists(hasText("Net pay mismatch", substring = true))
            onNodeWithText("Net pay mismatch", substring = true).assertTextContains("-", substring = true)
            onNodeWithText("Net pay mismatch", substring = true).performClick()
            // Inside the clickable net pay row, which merges its children.
            waitUntil { onAllNodesWithTag("payslip-net-difference", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("payslip-net-difference", useUnmergedTree = true)
                .assertTextContains("10.00 less than the net pay", substring = true)

            onNodeWithTag("payslip-edit").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-paid"))
            onNodeWithTag("payslip-paid").assertTextContains("10.00 less than the net pay", substring = true)
            onNodeWithTag("payslip-deduction-amount").performTextReplacement("205.00")
            onNodeWithTag("payslip-paid").assertTextContains("5.00 less than the net pay", substring = true)
            onNodeWithTag("payslip-deduction-amount").performTextReplacement("210.00")
            onNodeWithTag("payslip-paid").assertTextContains("the same as the net pay", substring = true)
        }
    }

    @Test
    fun `the edit form totals the earnings and deductions as they are typed`() {
        runMoneyManagerComposeUiTest {
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(payslip(LocalDate(2024, 6, 14), "Week 10"))
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                    )
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslip-edit"))
            onNodeWithTag("payslip-edit").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-earning-total"))
            onNodeWithTag("payslip-earning-total").assertTextEquals("1000.00")
            onNodeWithTag("payslip-deduction-total").assertTextEquals("200.00")

            onNodeWithTag("payslip-deduction-add").performClick()
            onAllNodesWithTag("payslip-deduction-amount")[1].performTextReplacement("50.50")
            onNodeWithTag("payslip-deduction-total").assertTextEquals("250.50")
            onNodeWithTag("payslip-earning-amount").performTextReplacement("1100.00")
            onNodeWithTag("payslip-earning-total").assertTextEquals("1100.00")
        }
    }

    @Test
    fun `an imported payslip is edited from its own lines`() {
        runMoneyManagerComposeUiTest {
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(payslip(LocalDate(2024, 6, 14), "Week 10"))
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            val edits = mutableListOf<Pair<Payslip, ManualPayslip>>()
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                        onEdit = { original, edited -> edits += original to edited },
                    )
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslip-edit"))
            onNodeWithTag("payslip-edit").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-deduction-amount").performTextReplacement("250.00")
            onNodeWithTag("payslip-save").performClick()
            waitUntil { edits.isNotEmpty() }

            val [original, edited] = edits.single()
            assertEquals(LocalDate(2024, 6, 14), original.payDate)
            assertEquals(
                ManualPayslip(
                    employer = "ACME WIDGETS LIMITED",
                    employeeNumber = "4711",
                    payDate = LocalDate(2024, 6, 14),
                    periodKind = "Week",
                    periodNumber = 10,
                    earnings = listOf(ManualItem("Salary", BigDecimal("1000.00"))),
                    deductions = listOf(ManualItem("Tax", BigDecimal("250.00"))),
                ),
                edited,
            )
        }
    }

    @Test
    fun `a payslip read with no period or gross pay can still be edited`() {
        runMoneyManagerComposeUiTest {
            val scanned = payslip(LocalDate(2021, 5, 21), "").filter { it.line == PayslipLine.EARNING || it.line == PayslipLine.DEDUCTION }
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(scanned)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            val edits = mutableListOf<ManualPayslip>()
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                        onEdit = { _, edited -> edits += edited },
                    )
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslip-edit"))
            onNodeWithTag("payslip-edit").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-save").performClick()
            waitUntil { edits.isNotEmpty() }

            val edited = edits.single()
            assertEquals("Month", edited.periodKind)
            assertEquals(2, edited.periodNumber)
            assertEquals(listOf(ManualItem("Salary", BigDecimal("1000.00"))), edited.earnings)
            assertEquals(listOf(ManualItem("Tax", BigDecimal("200.00"))), edited.deductions)
        }
    }

    @Test
    fun `focusing an amount selects it so typing replaces it`() {
        runMoneyManagerComposeUiTest {
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(payslip(LocalDate(2024, 6, 14), "Week 10"))
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            val edits = mutableListOf<ManualPayslip>()
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                        onEdit = { _, edited -> edits += edited },
                    )
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslip-edit"))
            onNodeWithTag("payslip-edit").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-earning-amount").requestFocus()
            onNodeWithTag("payslip-earning-amount").performTextInput("1234.56")
            // A click places the cursor after the focus selected the amount, and it is still all selected.
            onNodeWithTag("payslip-deduction-amount").performClick()
            onNodeWithTag("payslip-deduction-amount").performTextInput("250.00")
            onNodeWithTag("payslip-save").performClick()
            waitUntil { edits.isNotEmpty() }

            assertEquals(listOf(ManualItem("Salary", BigDecimal("1234.56"))), edits.single().earnings)
            assertEquals(listOf(ManualItem("Tax", BigDecimal("250.00"))), edits.single().deductions)
        }
    }

    @Test
    fun `saving an edit shows its progress then closes the form while the payslips reload`() {
        runMoneyManagerComposeUiTest {
            val importing = CompletableDeferred<Unit>()
            val week10 = payslip(LocalDate(2024, 6, 14), "Week 10")
            val week12 = payslip(LocalDate(2024, 6, 28), "Week 12")
            val transfers = MutableStateFlow(week10 + week12)
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns transfers
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = {},
                        onEdit = { _, _ ->
                            // As replacing it does: the payslip goes, then its edit comes back.
                            transfers.value = week12
                            importing.await()
                            transfers.value = week10 + week12
                        },
                    )
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslip-edit"))
            onNodeWithTag("payslip-edit").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-save").performClick()
            // Saving takes a while on a large database, so the form says it is working.
            waitUntilAtLeastOneExists(hasTestTag("payslip-saving"))
            importing.complete(Unit)
            waitUntilDoesNotExist(hasTestTag("payslip-save"), timeoutMillis = 5_000)
            waitForIdle()
        }
    }
}
