@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.payslips

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.unit.Density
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
import com.moneymanager.localsettings.MemoryLocalSettings
import com.moneymanager.localsettings.UiStateStore
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalUiStateStore
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals

class RunningTotalsScreenTest {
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
        sourceAccountId = if (line == PayslipLine.DEDUCTION || line == PayslipLine.NET) payroll else employer,
        sourceAccountName = "",
        targetAccountId =
            when (line) {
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

    private fun month(
        date: LocalDate,
        number: Int,
        gross: String? = null,
        tax: String? = null,
        pension: String? = null,
    ): List<PayslipTransfer> {
        val period = "Month $number"
        return listOfNotNull(
            line(date, period, PayslipLine.EARNING, "Salary", "1000.00"),
            line(date, period, PayslipLine.GROSS, "Gross pay", "1000.00"),
            line(date, period, PayslipLine.DEDUCTION, "Tax", "200.00"),
            line(date, period, PayslipLine.EMPLOYER_CONTRIBUTION, "ER-Royal London Employer", "50.00"),
            line(date, period, PayslipLine.NET, "Net pay", "800.00"),
            gross?.let { line(date, period, PayslipLine.ACCUMULATED_GROSS, "Year to date Gross Pay", it) },
            tax?.let { line(date, period, PayslipLine.ACCUMULATED_DEDUCTION, "Year to date Tax", it) },
            pension?.let { line(date, period, PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION, "Year to date ER-Royal London Employer", it) },
        )
    }

    // Month 2 is the first imported, Month 4 is missing, Month 6 prints too little tax, Month 7 prints no running
    // totals and Month 8 prints only one of them.
    private val year =
        month(LocalDate(2024, 5, 31), 2, "2000.00", "400.00", "100.00") +
            month(LocalDate(2024, 6, 28), 3, "3000.00", "600.00", "150.00") +
            month(LocalDate(2024, 8, 30), 5, "5000.00", "1000.00", "250.00") +
            month(LocalDate(2024, 9, 27), 6, "6000.00", "1100.00", "300.00") +
            month(LocalDate(2024, 10, 25), 7) +
            month(LocalDate(2024, 11, 29), 8, gross = "8000.00")

    private fun repositoryOf(
        transfers: List<PayslipTransfer>,
        salaryPayments: List<Transfer> = emptyList(),
    ) = mock<TransactionReadRepository> {
        every { getPayslipTransfers() } returns flowOf(transfers)
        every { getTransactionsByAccount(any()) } returns flowOf(salaryPayments)
    }

    @Test
    fun `a gap the bank paid is shown as its salary payment`() {
        runMoneyManagerComposeUiTest {
            val payment =
                Transfer(
                    id = TransferId(999),
                    timestamp = LocalDate(2024, 7, 28).atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
                    description = "ACME WIDGETS",
                    sourceAccountId = employer,
                    targetAccountId = bank,
                    amount = Money.fromDisplayValue(BigDecimal("800.00"), gbp),
                )
            val transfers =
                month(LocalDate(2024, 5, 31), 2, tax = "400.00") +
                    month(LocalDate(2024, 6, 28), 3, tax = "600.00") +
                    month(LocalDate(2024, 8, 30), 5, tax = "1000.00")
            val repository = repositoryOf(transfers, listOf(payment))
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(transactionRepository = repository, onOpenTransfer = { _, _ -> }, onOpenSource = {}, onFillIn = {})
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslips-filter-all"))
            onNodeWithTag("payslips-filter-all").performClick()
            openTaxYears()
            onNode(hasText("Month 5", substring = true) and hasTestTag("payslip-row")).performClick()
            onNodeWithText("Show the missing payslip").performScrollTo().performClick()
            // The payment's own entry, which offers to fill the payslip in.
            waitUntilAtLeastOneExists(hasText("The employer paid this", substring = true))
        }
    }

    @Test
    fun `a year that prints no totals at all says so in its grid`() {
        runMoneyManagerComposeUiTest {
            val repository = repositoryOf(month(LocalDate(2024, 3, 28), 12, tax = "2400.00") + month(LocalDate(2024, 4, 26), 1))
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(transactionRepository = repository, onOpenTransfer = { _, _ -> }, onOpenSource = {}, onFillIn = {})
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslip-running-totals-year"))
            // The newest tax year is listed first.
            onAllNodesWithTag("payslip-running-totals-year")[0].performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-running-totals-grid"))
            assertEquals(1, onAllNodesWithTag("payslip-grid-missing", useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `a total missing from the first payslip still leaves later ones their carried difference`() {
        runMoneyManagerComposeUiTest {
            // Taxable pay to date with no taxable pay of its own on any payslip: nothing there to carry.
            val taxable =
                listOf(LocalDate(2024, 8, 30), LocalDate(2024, 9, 27), LocalDate(2024, 10, 25), LocalDate(2024, 11, 29)).mapIndexed {
                    index,
                    date,
                    ->
                    line(
                        date,
                        "Month ${index + 5}",
                        PayslipLine.ACCUMULATED_GROSS_TAXABLE,
                        "Year to date Taxable Pay",
                        "${index + 5}000.00",
                    )
                }
            val shown =
                taxable +
                    month(LocalDate(2024, 8, 30), 5, gross = "5000.00") +
                    month(LocalDate(2024, 9, 27), 6, gross = "6000.00", tax = "1200.00") +
                    month(LocalDate(2024, 10, 25), 7, gross = "7000.00", tax = "1500.00") +
                    month(LocalDate(2024, 11, 29), 8, gross = "8000.00", tax = "1700.00")
            val repository = repositoryOf(shown)
            setContent {
                ProvideSchemaAwareScope {
                    PayslipsScreen(transactionRepository = repository, onOpenTransfer = { _, _ -> }, onOpenSource = {}, onFillIn = {})
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("payslip-running-totals-year"))
            onNodeWithTag("payslip-running-totals-year").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-running-totals-grid"))
            assertEquals(1, onAllNodesWithText("carried", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `a year of running totals shows its gaps breaks and missing totals`() {
        runMoneyManagerComposeUiTest {
            val repository =
                mock<TransactionReadRepository> {
                    every { getPayslipTransfers() } returns flowOf(year)
                    every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
                }
            // The grid was open when the screen was left.
            val uiState =
                UiStateStore(MemoryLocalSettings()).apply {
                    put("imports.payslips.selected", String.serializer(), "ACME WIDGETS LIMITED #4711|totals|2024/25")
                }
            val saved = mutableListOf<ManualPayslip>()
            setContent {
                // Half density, so the payslip is wide enough for its running totals to be columns.
                CompositionLocalProvider(LocalUiStateStore provides uiState, LocalDensity provides Density(0.5f)) {
                    ProvideSchemaAwareScope {
                        PayslipsScreen(
                            transactionRepository = repository,
                            onOpenTransfer = { _, _ -> },
                            onOpenSource = {},
                            onFillIn = { saved += it },
                        )
                    }
                }
            }

            // Its period, not the middle of the row, where a missing total opens the editor instead.
            fun gridRow(period: String) =
                onNode(hasText(period) and hasAnyAncestor(hasTestTag("payslip-running-totals-grid")), useUnmergedTree = true)

            waitUntilAtLeastOneExists(hasTestTag("payslip-running-totals-grid"))
            onNode(hasText("Before the first payslip")).assertExists()
            assertEquals(5, onAllNodesWithTag("payslip-grid-missing", useUnmergedTree = true).fetchSemanticsNodes().size)

            gridRow("Month 6").performClick()
            waitUntilAtLeastOneExists(hasText("The running totals stop adding up here"))
            onNodeWithText("less than the payslips add up to", substring = true).assertExists()
            onNodeWithText("Should be").assertExists()

            onNodeWithTag("payslip-running-totals-year").performClick()
            gridRow("Month 7").performClick()
            waitUntilAtLeastOneExists(hasText("This payslip has no running totals"))

            onNodeWithTag("payslip-running-totals-year").performClick()
            gridRow("Month 8").performClick()
            waitUntilAtLeastOneExists(hasText("Some running totals are not on this payslip"))
            onNodeWithText("Not printed: ", substring = true).assertExists()

            onNodeWithTag("payslip-running-totals-year").performClick()
            gridRow("Month 5").performClick()
            waitUntilAtLeastOneExists(hasText("The running totals include a missing payslip"))
            onNodeWithText("Show the missing payslip").performClick()
            onNodeWithTag("payslip-fill-in").performScrollTo().performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-save").performClick()
            waitUntil { saved.isNotEmpty() }

            // The filled-in payslip starts with the totals that add up: Month 3's and one month more.
            assertEquals(
                listOf(
                    ManualItem("Gross Pay", BigDecimal("4000.00")),
                    ManualItem("Tax", BigDecimal("800.00")),
                    ManualItem("ER-Royal London Employer", BigDecimal("200.00")),
                ),
                saved.single().accumulations,
            )
        }
    }

    @Test
    fun `fill in missing opens the payslip with its missing totals as what they should be`() {
        runMoneyManagerComposeUiTest {
            val edited = mutableListOf<ManualPayslip>()
            setGrid(onEdit = { edited += it })

            // Month 8 prints only its gross pay; it is the last payslip with totals to fill in.
            onAllNodesWithTag("payslip-grid-fill-missing").onLast().performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-changed-legend").assertExists()
            onNodeWithTag("payslip-save").performClick()
            waitUntil { edited.isNotEmpty() }

            val totals = edited.single().accumulations
            assertEquals(ManualItem("Gross Pay", BigDecimal("8000.00")), totals.first())
            assertEquals(ManualItem("ER-Royal London Employer", BigDecimal("400.00")), totals.single { it.label.startsWith("ER-") })
            assertEquals(3, totals.size)
            // Saving leaves the running totals in view.
            waitUntilDoesNotExist(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-running-totals-grid").assertExists()
        }
    }

    @Test
    fun `a skipped month is a row of the grid that fills in its payslip`() {
        runMoneyManagerComposeUiTest {
            val filled = mutableListOf<ManualPayslip>()
            setGrid(onFillIn = { filled += it })

            onNodeWithTag("payslip-grid-gap", useUnmergedTree = true).assertExists()
            onNodeWithTag("payslip-grid-fill-gap").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-changed-legend").assertDoesNotExist()
            onNodeWithTag("payslip-save").performClick()
            waitUntil { filled.isNotEmpty() }

            assertEquals(4, filled.single().periodNumber)
            waitUntilDoesNotExist(hasTestTag("payslip-save"))
            onNodeWithTag("payslip-running-totals-grid").assertExists()
        }
    }

    // The screen with 2024/25's running totals open, as when it was last left there.
    private fun ComposeUiTest.setGrid(
        onFillIn: (ManualPayslip) -> Unit = {},
        onEdit: (ManualPayslip) -> Unit = {},
    ) {
        val uiState =
            UiStateStore(MemoryLocalSettings()).apply {
                put("imports.payslips.selected", String.serializer(), "ACME WIDGETS LIMITED #4711|totals|2024/25")
            }
        val repository = repositoryOf(year)
        setContent {
            CompositionLocalProvider(LocalUiStateStore provides uiState, LocalDensity provides Density(0.5f)) {
                ProvideSchemaAwareScope {
                    PayslipsScreen(
                        transactionRepository = repository,
                        onOpenTransfer = { _, _ -> },
                        onOpenSource = {},
                        onFillIn = { onFillIn(it) },
                        onEdit = { _, payslip -> onEdit(payslip) },
                    )
                }
            }
        }
        waitUntilAtLeastOneExists(hasTestTag("payslip-running-totals-grid"))
    }
}
