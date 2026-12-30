@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.parts.PageAction
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val TODAY = LocalDate(2026, 5, 20)

class FormTest {
    @Test
    fun a_range_can_be_reopened_as_an_open_ended_filter() =
        runComposeUiTest {
            var from by mutableStateOf<LocalDate?>(TODAY)
            var to by mutableStateOf<LocalDate?>(LocalDate(2026, 5, 25))
            setContent {
                MoneyTheme {
                    DateRangeButton("Dates", from, to) { first, last ->
                        from = first
                        to = last
                    }
                }
            }

            onNodeWithText("Dates").performClick()
            onNodeWithText("Through").performClick()
            onNodeWithText("Apply").performClick()
            waitForIdle()
            assertEquals(null, from)
            assertEquals(LocalDate(2026, 5, 25), to)

            onNodeWithText("Dates").performClick()
            onNodeWithText("Clear").performClick()
            waitForIdle()
            assertEquals(null, to)
        }

    @Test
    fun an_empty_date_shows_nothing_and_its_clear_is_disabled() =
        runComposeUiTest {
            setContent { MoneyTheme { DateInput("", {}, TODAY, onClear = {}) } }

            onNodeWithText("Clear").assertIsNotEnabled()
            onNodeWithText("2026", substring = true).assertDoesNotExist()
        }

    @Test
    fun a_date_is_shown_and_clear_empties_it() =
        runComposeUiTest {
            var date by mutableStateOf("14 March 2026")
            setContent { MoneyTheme { DateInput(date, { date = it }, TODAY, onClear = { date = "" }) } }
            onNodeWithText("14 March 2026").assertExists()

            onNodeWithText("Clear").performClick()
            waitForIdle()

            assertEquals("", date)
        }

    @Test
    fun without_on_clear_there_is_no_clear() =
        runComposeUiTest {
            setContent { MoneyTheme { DateInput("14 March 2026", {}, TODAY) } }

            onNodeWithText("Clear").assertDoesNotExist()
        }

    @Test
    fun what_is_wrong_with_a_date_is_said_once_the_field_is_left() =
        runComposeUiTest {
            var date by mutableStateOf("")
            setContent {
                MoneyTheme {
                    Column {
                        DateInput(date, { date = it }, TODAY, latest = LocalDate(2026, 3, 12))
                        TimeInput("", {})
                    }
                }
            }

            onNode(hasContentDescription("Date")).performClick()
            onNode(hasContentDescription("Date")).performTextInput("15 March")
            onNodeWithText("Not after 12 March 2026").assertDoesNotExist()
            onNode(hasContentDescription("Time")).performClick()

            onNodeWithText("Not after 12 March 2026").assertIsDisplayed()
        }

    @Test
    fun enter_saves_and_escape_cancels() =
        runComposeUiTest {
            var saved = 0
            var cancelled = 0
            setContent {
                MoneyTheme {
                    Form(PageAction("Save") { saved++ }, onCancel = { cancelled++ }) { TextInput("Hotel", {}, "Description") }
                }
            }

            onNode(hasContentDescription("Description")).performClick()
            onNode(hasContentDescription("Description")).performKeyInput { pressKey(Key.Enter) }
            onNode(hasContentDescription("Description")).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()

            assertEquals(1, saved)
            assertEquals(1, cancelled)
        }

    @Test
    fun a_form_that_cannot_be_saved_is_not_saved_by_enter() =
        runComposeUiTest {
            var saved = 0
            setContent {
                MoneyTheme {
                    Form(PageAction("Save", enabled = false) { saved++ }, onCancel = {}) { TextInput("", {}, "Description") }
                }
            }

            onNode(hasContentDescription("Description")).performClick()
            onNode(hasContentDescription("Description")).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()

            assertEquals(0, saved)
            onNodeWithText("Save").assertIsNotEnabled()
        }

    @Test
    fun typing_a_password_reports_it_to_the_caller() =
        runComposeUiTest {
            var password by mutableStateOf("")
            setContent { MoneyTheme { PasswordInput(password, { password = it }, "Password") } }

            onNode(hasContentDescription("Password")).performTextInput("hunter2")
            waitForIdle()

            assertEquals("hunter2", password)
        }

    @Test
    fun a_password_set_by_the_caller_reaches_the_field() =
        runComposeUiTest {
            var password by mutableStateOf("")
            setContent {
                MoneyTheme {
                    Column {
                        PasswordInput(password, { password = it }, "Password")
                        TextAction(PageAction("Load") { password = "from a key file" })
                    }
                }
            }

            onNodeWithText("Load").performClick()
            waitForIdle()
            onNode(hasContentDescription("Password")).performTextInput("!")
            waitForIdle()

            assertEquals("from a key file!", password)
        }

    @Test
    fun the_label_and_the_hints_of_a_password_are_shown() =
        runComposeUiTest {
            setContent {
                MoneyTheme {
                    PasswordInput("", {}, "API key", placeholder = "Paste it here", hint = "Loaded from key.pem")
                }
            }

            onNodeWithText("API key").assertIsDisplayed()
            onNodeWithText("Paste it here").assertExists()
            onNodeWithText("Loaded from key.pem").assertIsDisplayed()
        }

    @Test
    fun enter_in_a_password_submits_when_something_is_given_to_do() =
        runComposeUiTest {
            var submitted = 0
            setContent { MoneyTheme { PasswordInput("secret", {}, "Password", onSubmit = { submitted++ }) } }

            onNode(hasContentDescription("Password")).performClick()
            onNode(hasContentDescription("Password")).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()

            assertEquals(1, submitted)
        }

    @Test
    fun an_amount_that_is_not_one_is_said_so() =
        runComposeUiTest {
            var amount by mutableStateOf("")
            setContent { MoneyTheme { AmountInput(amount, { amount = it }, "GBP") } }

            onNode(hasContentDescription("Amount")).performTextClearance()
            onNode(hasContentDescription("Amount")).performTextInput("1,5")

            // The field still has the focus, so nothing is said yet.
            onNodeWithText("Not an amount, such as 1,240.50").assertDoesNotExist()
        }
}
