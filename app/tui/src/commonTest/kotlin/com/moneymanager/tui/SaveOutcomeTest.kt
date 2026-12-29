package com.moneymanager.tui

import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

class SaveOutcomeTest {
    @Test
    fun a_refusal_is_shown_before_or_after_confirmation() =
        driven(seed = false) {
            val prompter = DialogPrompter()
            val scope = PlaceScope(session, pages, prompter, 80, 24, CoroutineScope(currentCoroutineContext()), locked = false)
            var saved = false

            scope.settle(SaveOutcome.Refused("Cannot make this change")) { saved = true }
            assertEquals(Notice("Cannot make this change", error = true), prompter.notice)
            scope.settle(SaveOutcome.Asks(Preview("Save changes", emptyList())) { SaveOutcome.Refused("Preview is stale") }) {
                saved = true
            }

            assertEquals("Preview is stale", assertNotNull(session.proposal).confirm())
            assertFalse(saved)
            session.proposal = null
        }
}
