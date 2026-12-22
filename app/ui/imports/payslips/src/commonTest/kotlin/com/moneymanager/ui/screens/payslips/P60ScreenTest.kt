@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkP60Strategies.ManualP60
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.P60Line
import com.moneymanager.domain.model.P60Transfer
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals

class P60ScreenTest {
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val employer = AccountId(1)
    private val payroll = AccountId(2)
    private val hmrc = AccountId(3)
    private val zone = TimeZoneContext.System.get("Europe/London")
    private val employment = "ACME WIDGETS LIMITED #4711"
    private var nextId = 1L

    private fun gbp(amount: String) = Money.fromDisplayValue(BigDecimal(amount), gbp)

    private fun payslipLine(
        line: PayslipLine,
        description: String,
        amount: String,
    ) = PayslipTransfer(
        transferId = TransferId(nextId++),
        timestamp = LocalDate(2024, 6, 28).atStartOfDayIn(zone),
        description = description,
        sourceAccountId = if (line == PayslipLine.GROSS) employer else payroll,
        sourceAccountName = "",
        targetAccountId = if (line == PayslipLine.GROSS) payroll else hmrc,
        targetAccountName = "",
        amount = gbp(amount),
        employment = employment,
        line = line,
        period = "Month 3",
        excluded = false,
        observationCount = 2,
    )

    private fun p60Line(
        line: P60Line,
        amount: String,
    ) = P60Transfer(
        transferId = TransferId(nextId++),
        timestamp = LocalDate(2025, 4, 5).atStartOfDayIn(zone),
        description = line.value,
        sourceAccountId = payroll,
        sourceAccountName = "",
        targetAccountId = hmrc,
        targetAccountName = "",
        amount = gbp(amount),
        employment = employment,
        taxYear = 2024,
        line = line,
        taxCode = "1257L",
        niLetter = "A",
        niBands = "6396/6000/36000",
    )

    private val payslips =
        listOf(
            payslipLine(PayslipLine.GROSS, "Gross pay", "5000.00"),
            payslipLine(PayslipLine.DEDUCTION, "Tax (Code 1257L M3)", "1000.00"),
            payslipLine(PayslipLine.DEDUCTION, "NI (Category A)", "400.00"),
        )

    private fun repository(p60: List<P60Transfer>) =
        mock<TransactionReadRepository> {
            every { getPayslipTransfers() } returns flowOf(payslips)
            every { getP60Transfers() } returns flowOf(p60)
            every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
        }

    @Test
    fun `a P60 that differs from its payslips is flagged with its figures`() {
        runMoneyManagerComposeUiTest {
            val repository =
                repository(
                    listOf(p60Line(P60Line.PAY, "5000.00"), p60Line(P60Line.TAX, "1500.00"), p60Line(P60Line.NATIONAL_INSURANCE, "400.00")),
                )
            setContent {
                ProvideSchemaAwareScope {
                    P60Screen(transactionRepository = repository, onOpenPayslip = {}, onOpenSource = {}, onFillIn = {})
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("p60-detail"))
            onNode(hasTestTag("p60-employment") and hasText("ACME WIDGETS LIMITED") and hasText("1 to check")).assertExists()
            waitUntilAtLeastOneExists(hasText("Differs from payslips"))
            waitUntilAtLeastOneExists(hasText("£500.00 more on the P60", substring = true))
        }
    }

    @Test
    fun `a year with payslips and no P60 is filled in from the payslips`() {
        runMoneyManagerComposeUiTest {
            val repository = repository(emptyList())
            val saved = mutableListOf<ManualP60>()
            setContent {
                ProvideSchemaAwareScope {
                    P60Screen(
                        transactionRepository = repository,
                        onOpenPayslip = {},
                        onOpenSource = {},
                        onFillIn = { saved += it },
                    )
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("p60-fill"))
            onNodeWithTag("p60-fill").performClick()
            waitUntilAtLeastOneExists(hasTestTag("p60-save"), timeoutMillis = 10_000)
            onNodeWithTag("p60-save").performClick()
            waitUntil { saved.isNotEmpty() }

            val p60 = saved.single()
            assertEquals("ACME WIDGETS LIMITED", p60.employer)
            assertEquals("4711", p60.employeeNumber)
            assertEquals(2024, p60.taxYear)
            assertEquals("1257L", p60.taxCode)
            assertEquals(BigDecimal("5000.00"), p60.pay)
            assertEquals(BigDecimal("1000.00"), p60.tax)
            assertEquals(BigDecimal("400.00"), p60.employeeNi)
        }
    }
}
