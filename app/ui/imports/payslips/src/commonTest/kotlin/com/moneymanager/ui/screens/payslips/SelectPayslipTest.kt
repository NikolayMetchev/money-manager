package com.moneymanager.ui.screens.payslips

import com.moneymanager.localsettings.MemoryLocalSettings
import com.moneymanager.localsettings.UiStateStore
import com.moneymanager.reconciliation.PayPeriod
import com.moneymanager.reconciliation.PayPeriodKind
import com.moneymanager.reconciliation.Payslip
import kotlinx.datetime.LocalDate
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SelectPayslipTest {
    @Test
    fun `payslips of one pay date in different periods have their own keys`() {
        val day = LocalDate(2024, 6, 28)
        val week11 = Payslip("ACME WIDGETS LIMITED #4711", day, PayPeriod(2024, PayPeriodKind.WEEK, 11), emptyList())
        val week12 = week11.copy(period = PayPeriod(2024, PayPeriodKind.WEEK, 12))

        assertNotEquals(PayslipEntry.Imported(week11).key, PayslipEntry.Imported(week12).key)
    }

    @Test
    fun `selecting a payslip remembers it where the Payslips tab restores its selection from`() {
        val store = UiStateStore(MemoryLocalSettings())
        val payslip = Payslip("ACME WIDGETS LIMITED #4711", LocalDate(2024, 6, 28), null, emptyList())

        selectPayslip(store, payslip)

        assertEquals(PayslipEntry.Imported(payslip).key, store.get(PAYSLIP_SELECTION_KEY, String.serializer()))
    }
}
