package com.moneymanager.ui.screens.payslips

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import kotlin.test.Test
import kotlin.test.assertEquals

class CompareLinesTest {
    private val salary = ManualItem("Salary", BigDecimal("1000.00"))

    @Test
    fun `a duplicate of a saved line is added`() {
        val comparison = compareLines(listOf(ItemDraft("Salary", "1000.00"), ItemDraft("Salary", "1000.00")), listOf(salary))
        assertEquals(setOf(1), comparison.changed)
        assertEquals(emptyList(), comparison.removed)
    }

    @Test
    fun `one of two identical saved lines removed is shown`() {
        val comparison = compareLines(listOf(ItemDraft("salary", "1,000.00")), listOf(salary, salary))
        assertEquals(emptySet(), comparison.changed)
        assertEquals(listOf(salary), comparison.removed)
    }
}
