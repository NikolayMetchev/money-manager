package com.moneymanager.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.core.Appearance
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.VerdictLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DetailPageTest {
    @Test
    fun the_parts_are_under_each_other_in_the_order_a_person_reads_them() =
        runComposeUiTest {
            setContent {
                MoneyTheme(Appearance.LIGHT) {
                    DetailPage(
                        "Payment",
                        facts = listOf("2 May 2026"),
                        answer = { Words("47.30 GBP") },
                        verdict = listOf(VerdictLine(Standing.AGREES, "Agrees")),
                        why = FoldedPart("Two records") { Words("According to the statement") },
                        history = FoldedPart("One change") { Words("Added on 3 May") },
                    ) { item { Words("Everyday account") } }
                }
            }
            val tops =
                listOf("Payment", "2 May 2026", "47.30 GBP", "Agrees", "Everyday account", "Why", "History")
                    .map { onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }

            assertEquals(tops.sorted(), tops)
        }

    @Test
    fun what_is_wrong_is_said_first_with_what_puts_it_right() =
        runComposeUiTest {
            var filled = false
            setContent {
                MoneyTheme(Appearance.LIGHT) {
                    DetailPage(
                        "Payslip",
                        verdict =
                            listOf(
                                VerdictLine(Standing.AGREES, "It adds up"),
                                VerdictLine(
                                    Standing.DIFFERS,
                                    "Month 10 is missing",
                                    actions = listOf(PageAction("Fill in") { filled = true }),
                                ),
                            ),
                    )
                }
            }
            val missing = onNodeWithText("Month 10 is missing").fetchSemanticsNode().positionInRoot.y
            val addsUp = onNodeWithText("It adds up").fetchSemanticsNode().positionInRoot.y
            onNodeWithText("Fill in").performClick()

            assertTrue(missing < addsUp)
            assertTrue(filled)
        }

    @Test
    fun why_and_history_open_independently() =
        runComposeUiTest {
            setContent {
                MoneyTheme(Appearance.LIGHT) {
                    DetailPage(
                        "Payment",
                        why = FoldedPart("Two records") { Words("According to the statement") },
                        history = FoldedPart("One change") { Words("Added on 3 May") },
                    )
                }
            }
            onNodeWithText("According to the statement").assertDoesNotExist()
            onNodeWithText("Added on 3 May").assertDoesNotExist()
            onNodeWithText("Why").performClick()
            onNodeWithText("According to the statement").assertIsDisplayed()
            onNodeWithText("Added on 3 May").assertDoesNotExist()
            onNodeWithText("History").performClick()
            onNodeWithText("Added on 3 May").assertIsDisplayed()
            onNodeWithText("According to the statement").assertIsDisplayed()
        }

    @Test
    fun a_page_leaves_out_what_it_has_no_use_for() =
        runComposeUiTest {
            setContent {
                MoneyTheme(Appearance.LIGHT) { DetailPage("Payment") }
            }
            onNodeWithText("Payment").assertIsDisplayed()
            onNodeWithText("Why").assertDoesNotExist()
            onNodeWithText("History").assertDoesNotExist()
        }

    @Test
    fun long_details_are_drawn_only_as_far_as_they_are_scrolled() =
        runComposeUiTest {
            setContent {
                MoneyTheme(Appearance.LIGHT) {
                    DetailPage("Account") { items(10_000) { Words("Row $it") } }
                }
            }
            onNodeWithText("Row 9999").assertDoesNotExist()

            onNode(hasScrollAction()).performScrollToNode(hasText("Row 9999"))

            onNodeWithText("Row 9999").assertIsDisplayed()
        }

    @Test
    fun a_page_opened_from_another_goes_back_to_it() =
        runComposeUiTest {
            var back = false
            setContent {
                MoneyTheme(Appearance.LIGHT) { DetailPage("Payment", back = PageAction("Back") { back = true }) }
            }

            onNodeWithContentDescription("Back").performClick()

            assertTrue(back)
        }
}
