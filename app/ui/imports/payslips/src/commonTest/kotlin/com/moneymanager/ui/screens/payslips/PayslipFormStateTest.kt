package com.moneymanager.ui.screens.payslips

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PayslipFormStateTest {
    private val payslip =
        ManualPayslip(
            employer = "ACME LTD",
            employeeNumber = "4711",
            payDate = LocalDate(2024, 6, 28),
            periodKind = "Month",
            periodNumber = 3,
            earnings = listOf(ManualItem("SALARY", BigDecimal("1000.00"))),
            deductions = emptyList(),
        )

    @Test
    fun `a negative employer contribution says it cannot be negative rather than unreadable`() {
        val state = PayslipFormState(payslip.copy(employerContributions = listOf(ManualItem("Employer Pension", BigDecimal("-10.00")))))
        assertEquals(listOf("An employer contribution can't be negative."), state.problems)
        assertNull(state.toPayslip())
    }
}
