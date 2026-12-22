@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.screens.parts

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val NEW_NAME = "Name of a new one"

class DialogTest {
    private var result: String? = null
    private var answered = false

    private fun ComposeUiTest.show(
        existing: List<String>?,
        create: String? = null,
    ) {
        setContent {
            MoneyTheme {
                NameDialog(
                    title = "Databases",
                    suffix = ".db",
                    onResult = {
                        result = it
                        answered = true
                    },
                    existing = existing,
                    create = create,
                )
            }
        }
    }

    private fun ComposeUiTest.typeName(name: String) {
        onNode(hasContentDescription(NEW_NAME)).performTextClearance()
        onNode(hasContentDescription(NEW_NAME)).performTextInput(name)
    }

    @Test
    fun only_those_with_the_suffix_are_offered_and_the_one_picked_is_returned() =
        runComposeUiTest {
            show(listOf("work.db", "home.db", "notes.txt"))

            onNodeWithText("notes.txt").assertDoesNotExist()
            onNodeWithText("home.db").performClick()

            assertEquals("home.db", result)
        }

    @Test
    fun it_says_so_when_there_is_none() =
        runComposeUiTest {
            show(emptyList())

            onNodeWithText("None found").assertExists()
            onNodeWithText("Cancel").performClick()

            assertEquals(true, answered)
            assertNull(result)
        }

    @Test
    fun a_new_name_gets_the_suffix() =
        runComposeUiTest {
            show(existing = null, create = "money.db")

            typeName("  budget  ")
            onNodeWithText("Create").performClick()

            assertEquals("budget.db", result)
        }

    @Test
    fun a_suffix_already_typed_is_kept_and_a_blank_name_is_refused() =
        runComposeUiTest {
            show(existing = null, create = "money.db")

            typeName(" ")
            onNodeWithText("Create").assertIsNotEnabled()
            typeName("budget.db")
            onNodeWithText("Create").performClick()

            assertEquals("budget.db", result)
        }

    @Test
    fun with_both_one_that_is_there_can_be_opened() =
        runComposeUiTest {
            show(listOf("work.db"), create = "money.db")

            onNodeWithText("work.db").performClick()

            assertEquals("work.db", result)
        }

    @Test
    fun with_none_there_the_proposed_one_can_be_made() =
        runComposeUiTest {
            show(emptyList(), create = "money.db")

            onNodeWithText("Create").performClick()

            assertEquals("money.db", result)
        }

    @Test
    fun it_can_be_cancelled() =
        runComposeUiTest {
            show(listOf("work.db"), create = "money.db")

            onNodeWithText("Cancel").performClick()

            assertEquals(true, answered)
            assertNull(result)
        }
}
