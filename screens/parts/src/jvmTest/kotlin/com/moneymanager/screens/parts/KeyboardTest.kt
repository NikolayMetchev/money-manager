@file:OptIn(ExperimentalTestApi::class)

package com.moneymanager.screens.parts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.test.screens.usable.misfits
import com.moneymanager.test.screens.usable.notReachedByTab
import com.moneymanager.test.screens.usable.unusable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class KeyboardTest {
    @Test
    fun what_has_the_focus_has_a_ring_around_it() =
        runComposeUiTest {
            setContent { MoneyTheme { TextAction(PageAction("Save") {}, Modifier.testTag("save")) } }

            fun edge() = onNode(hasText("Save")).captureToImage().toPixelMap().let { it[it.width / 2, 0] }

            val before = edge()
            onNode(hasText("Save")).performSemanticsAction(SemanticsActions.RequestFocus)
            waitForIdle()

            assertNotEquals(before, edge())
        }

    @Test
    fun tab_leaves_a_field_of_several_lines_without_writing_into_it() =
        runComposeUiTest {
            var written = ""
            setContent {
                MoneyTheme {
                    Column {
                        TextArea(written, { written = it }, "Query")
                        TextAction(PageAction("Try") {})
                    }
                }
            }
            onNode(hasContentDescription("Query")).performSemanticsAction(SemanticsActions.RequestFocus)

            onNode(hasContentDescription("Query")).performKeyInput { pressKey(Key.Tab) }
            waitForIdle()

            onNode(hasText("Try")).assertIsFocused()
            assertEquals("", written)
        }

    @Test
    fun a_dialog_is_used_by_keyboard() =
        runComposeUiTest {
            var left = false
            setContent {
                MoneyTheme {
                    AskDialog("Remove it?", listOf("It can be undone."), PageAction("Remove") {}, PageAction("Keep") { left = true })
                }
            }

            assertEquals(emptyList(), unusable() + notReachedByTab())
            onNode(hasText("Keep")).performSemanticsAction(SemanticsActions.RequestFocus)
            onNode(hasText("Keep")).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()

            assertTrue(left)
        }

    /** The checks that every page goes through have to notice what they are for. */
    @Test
    fun a_control_without_a_name_and_one_that_only_a_pointer_reaches_are_noticed() =
        runComposeUiTest {
            setContent {
                MoneyTheme {
                    Column {
                        TextAction(PageAction("×") {})
                        Box(Modifier.size(20.dp).testTag("tapped").then(tapped()))
                    }
                }
            }

            val found = unusable()

            assertTrue(found.any { "\"×\" has no name" in it }, "$found")
            assertTrue(found.any { "can't have the keyboard's focus" in it }, "$found")
        }

    @Test
    fun words_that_large_type_cuts_off_are_noticed() =
        runComposeUiTest {
            setContent { MoneyTheme { Box(Modifier.height(8.dp).testTag("screen")) { Words("A figure that matters") } } }

            val found = misfits(hasTestTag("screen"), largeType = true)

            assertTrue(found.any { "is cut off" in it }, "$found")
        }
}

/** What a page must not do: heard by a screen reader as something to press, which the keyboard can't get to. */
private fun tapped() =
    Modifier.semantics {
        contentDescription = "Tapped"
        onClick { true }
    }
