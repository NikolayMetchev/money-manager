package com.moneymanager.screens.frame

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.pages.frame.Place
import kotlin.test.Test
import kotlin.test.assertEquals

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

    @Test
    fun it_opens_at_the_place_given_and_says_where_it_goes() =
        runComposeUiTest {
            val opened = mutableListOf<Place>()
            setContent { AppFrame(opensWith = Place.SOURCES, onOpen = { opened += it }) }
            onNodeWithText(Place.SOURCES.question).assertIsDisplayed()

            onNodeWithText(Place.CHECKS.title).performClick()

            waitForIdle()
            assertEquals(listOf(Place.CHECKS), opened)
        }
}
