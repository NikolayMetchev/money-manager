package com.moneymanager.screens.frame

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.pages.frame.Place
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class AppFrameTest {
    @Test
    fun every_place_can_be_opened() =
        runComposeUiTest {
            setContent { AppFrame() }
            onNodeWithText(Place.FIRST.question).assertIsDisplayed()

            for (place in Place.entries - Place.FIRST) {
                onNodeWithText(place.title).performClick()
                onNodeWithText(place.question).assertIsDisplayed()
            }
        }
}
