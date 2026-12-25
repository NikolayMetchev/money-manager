@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.screens.parts

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

private const val ROWS = 2_000
private const val DATE = "A day in 2024"

class DateWhileScrollingTest {
    private fun ComposeUiTest.list() {
        setContent {
            MoneyTheme {
                val state = rememberLazyListState()
                DateWhileScrolling(state, { DATE }) {
                    LazyColumn(Modifier.height(400.dp).testTag("list"), state) {
                        items(ROWS, { it }) { Words("Payment $it", Modifier.height(20.dp)) }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.said(): Int = onAllNodesWithText(DATE).fetchSemanticsNodes().size

    @Test
    fun a_fling_says_the_date_until_the_list_has_rested() =
        runComposeUiTest {
            list()
            assertEquals(0, said())

            onNodeWithTag("list").performTouchInput { swipeUp(durationMillis = 60) }
            mainClock.advanceTimeBy(200)
            assertEquals(1, said())

            mainClock.advanceTimeBy(20_000)
            assertEquals(0, said())
        }

    @Test
    fun slow_scrolling_says_nothing() =
        runComposeUiTest {
            list()

            onNodeWithTag("list").performTouchInput { swipeUp(startY = bottom, endY = bottom - 80f, durationMillis = 2_000) }
            mainClock.advanceTimeBy(200)

            assertEquals(0, said())
        }
}
