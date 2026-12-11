package com.moneymanager.ui.screens.payslips

import com.moneymanager.localsettings.MemoryLocalSettings
import com.moneymanager.localsettings.UiStateStore
import com.moneymanager.reconciliation.Payslip
import kotlinx.datetime.LocalDate
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals

class SelectPayslipTest {
    @Test
    fun `selecting a payslip remembers it where the Payslips tab restores its selection from`() {
        val store = UiStateStore(MemoryLocalSettings())
        val payslip = Payslip("ACME WIDGETS LIMITED #4711", LocalDate(2024, 6, 28), null, emptyList())

        selectPayslip(store, payslip)

        assertEquals(PayslipEntry.Imported(payslip).key, store.get(PAYSLIP_SELECTION_KEY, String.serializer()))
    }
}
