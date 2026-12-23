package com.moneymanager.screens.frame

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test

private const val TITLE = "Money Manager could not start"

class ErrorScreenTest {
    @Test
    fun it_says_why_the_app_could_not_start() =
        runComposeUiTest {
            setContent { ErrorScreen("The database could not be opened") }

            onNodeWithText(TITLE).assertIsDisplayed()
            onNodeWithText("The database could not be opened").assertIsDisplayed()
            onNodeWithText("Details").assertDoesNotExist()
        }

    @Test
    fun what_the_error_said_of_itself_is_shown() =
        runComposeUiTest {
            setContent { ErrorScreen("It failed", "java.sql.SQLException: no connection") }

            onNodeWithText("Details").assertIsDisplayed()
            onNodeWithText("java.sql.SQLException: no connection").assertIsDisplayed()
        }

    @Test
    fun a_long_error_is_shortened() =
        runComposeUiTest {
            val long = "x".repeat(600)
            setContent { ErrorScreen("It failed", long) }

            onNodeWithText("x".repeat(500) + "...").assertIsDisplayed()
        }

    @Test
    fun a_message_of_several_lines_is_shown_whole() =
        runComposeUiTest {
            val message = "The database could not be opened\nLook at its settings"
            setContent { ErrorScreen(message) }

            onNodeWithText(message).assertIsDisplayed()
        }

    @Test
    fun an_empty_message_still_says_that_it_could_not_start() =
        runComposeUiTest {
            setContent { ErrorScreen("") }

            onNodeWithText(TITLE).assertIsDisplayed()
        }
}
