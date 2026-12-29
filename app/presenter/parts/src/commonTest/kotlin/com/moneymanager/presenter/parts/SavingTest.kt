package com.moneymanager.presenter.parts

import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.RequestStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class SavingTest {
    @Test
    fun a_refusal_says_all_reported_problems() {
        val report = ImportReport(RequestStatus.REFUSED, problems = listOf("First problem", "Second problem"))
        assertEquals(SaveOutcome.Refused("First problem Second problem"), report.saveResult<Unit>())
    }

    @Test
    fun a_refusal_without_problems_says_whether_the_preview_can_be_tried_again() {
        val refused = ImportReport(RequestStatus.REFUSED)
        assertEquals("It could not be done", refused.saveRefusal())
        assertEquals(SAVE_STALE, refused.saveRefusal(afterConfirmation = true))
        assertEquals(SAVE_STALE, ImportReport(RequestStatus.STALE).saveRefusal())
    }
}
