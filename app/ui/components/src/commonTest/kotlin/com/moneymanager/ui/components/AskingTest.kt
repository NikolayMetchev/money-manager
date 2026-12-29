@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import kotlin.test.Test
import kotlin.test.assertEquals

class AskingTest {
    @Test
    fun a_failed_confirmation_closes_the_preview_and_shows_the_refusal() =
        runComposeUiTest {
            var saved = false
            setContent {
                MoneyTheme {
                    val asking = rememberAsking(Unit)
                    Button(onClick = {
                        asking.ask(onSaved = { saved = true }) {
                            SaveOutcome.Asks(Preview("Save changes", listOf("These will be changed"))) {
                                SaveOutcome.Refused("The preview is stale")
                            }
                        }
                    }) { Text("Start save") }
                }
            }

            onNodeWithText("Start save").performClick()
            onNode(hasText("Save changes") and hasClickAction()).performClick()
            onNodeWithText("These will be changed").assertDoesNotExist()
            onNodeWithText("The preview is stale").assertExists()
            assertEquals(false, saved)
        }
}
