@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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

class PayslipListTest {
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private var nextId = 1L

    // A payslip of gross pay into the payroll and net pay out to the bank.
    private fun payslip(
        date: LocalDate,
        period: String,
    ) = listOf(
        PayslipLine.GROSS to (AccountId(1) to AccountId(2)),
        PayslipLine.NET to (AccountId(2) to AccountId(3)),
    ).map { [line, accounts] ->
        PayslipTransfer(
            transferId = TransferId(nextId++),
            timestamp = date.atStartOfDayIn(TimeZoneContext.System.get("Europe/London")),
            description = line.name,
            sourceAccountId = accounts.first,
            sourceAccountName = "",
            targetAccountId = accounts.second,
            targetAccountName = "",
            amount = Money.fromDisplayValue(BigDecimal("1000.00"), gbp),
            employment = "ACME WIDGETS LIMITED #4711",
            line = line,
            period = period,
            excluded = false,
            observationCount = if (line == PayslipLine.NET) 2 else 1,
        )
    }

    @Test
    fun `tax years start folded and open one at a time`() {
        runMoneyManagerComposeUiTest {
            val transfers =
                payslip(LocalDate(2024, 3, 28), "Month 12") +
                    payslip(LocalDate(2024, 4, 26), "Month 1") +
                    payslip(LocalDate(2024, 5, 31), "Month 2")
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

            waitUntilAtLeastOneExists(hasTestTag("payslips-filter-all"))
            onNodeWithTag("payslips-filter-all").performClick()
            waitForIdle()
            assertEquals(0, onAllNodesWithTag("payslip-row").fetchSemanticsNodes().size)

            // The newest tax year is listed first, so the second header is 2023/24's.
            onAllNodesWithTag("payslip-tax-year")[1].performClick()
            waitForIdle()
            assertEquals(1, onAllNodesWithTag("payslip-row").fetchSemanticsNodes().size)

            onAllNodesWithTag("payslip-tax-year")[0].performClick()
            waitForIdle()
            assertEquals(3, onAllNodesWithTag("payslip-row").fetchSemanticsNodes().size)

            onAllNodesWithTag("payslip-tax-year")[1].performClick()
            waitForIdle()
            assertEquals(2, onAllNodesWithTag("payslip-row").fetchSemanticsNodes().size)
        }
    }
}
