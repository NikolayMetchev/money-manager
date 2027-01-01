@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.Figure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val PAYMENTS = List(200) { "Payment $it" }

class ListTest {
    @Test
    fun the_keys_move_the_chosen_row_and_bring_it_into_sight() =
        runComposeUiTest {
            var chosen by mutableStateOf<String?>(null)
            setContent {
                MoneyTheme {
                    RowList(PAYMENTS, { it }, Modifier.height(300.dp), chosen = chosen, onChoose = { chosen = it }) {
                        ListRow(it, chosen = it == chosen, onClick = { chosen = it })
                    }
                }
            }
            onNodeWithText("Payment 1").performClick()
            waitForIdle()

            onNodeWithText("Payment 1").performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
            assertEquals("Payment 2", chosen)

            onNodeWithText("Payment 2").performKeyInput { pressKey(Key.MoveEnd) }
            waitForIdle()
            assertEquals("Payment 199", chosen)
            onNodeWithText("Payment 199").assertIsDisplayed().assertIsSelected()
        }

    @Test
    fun it_asks_for_more_when_it_is_near_an_end() =
        runComposeUiTest {
            var more = 0
            var chosen by mutableStateOf<String?>(null)
            setContent {
                MoneyTheme {
                    RowList(PAYMENTS, { it }, Modifier.height(300.dp), chosen = chosen, onNearEnd = { more++ }) {
                        ListRow(it)
                    }
                }
            }
            waitForIdle()
            assertEquals(0, more)

            chosen = "Payment 190"
            waitForIdle()

            assertTrue(more > 0)
            onNodeWithText("Payment 190").assertIsDisplayed()
        }

    @Test
    fun a_part_that_cannot_be_read_says_why_and_can_be_tried_again() =
        runComposeUiTest {
            var tried = 0
            setContent {
                MoneyTheme {
                    RowList(listOf("Hotel"), { it }, later = ListPart.Failed("The disk is full") { tried++ }) { ListRow(it) }
                }
            }

            onNodeWithText("The disk is full").assertIsDisplayed()
            onNodeWithText("Try again").performClick()

            assertEquals(1, tried)
        }

    @Test
    fun a_fee_is_said_under_its_amount_and_the_others_together() =
        runComposeUiTest {
            setContent {
                MoneyTheme {
                    ListRow(
                        "Conversion",
                        amounts = listOf(Figure("-3", "NEXO"), Figure("+1", "BNB")),
                        amountFees = listOf(listOf(Figure("0.01", "BNB"))),
                        fees = listOf(Figure("0.02", "BNB"), Figure("0.03", "BNB")),
                    )
                    ListRow("Transfer", fees = listOf(Figure("0.25", "GBP")))
                }
            }

            onNodeWithText("Fee 0.01 BNB", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Fees", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("0.02 BNB", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("0.03 BNB", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Fee 0.25 GBP", useUnmergedTree = true).assertIsDisplayed()
        }
}
