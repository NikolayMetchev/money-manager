@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.matchesQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val CREATE = "+ Create a new one"
private val FRUIT = listOf("Apple", "Banana", "Cherry")

private class Events {
    var picked: String? = null
    var created = 0
    var submitted = 0
    var cancelled = 0
}

private fun rows(
    query: String,
    items: List<String>,
    events: Events,
    onPick: (String) -> Unit,
) = PickerRows(
    pinned = listOf(PickerRow(CREATE) { events.created++ }),
    options =
        items
            .filter { matchesQuery(query, it) }
            .map { item ->
                PickerRow(item) {
                    onPick(item)
                    events.picked = item
                }
            },
)

@Composable
private fun Fruit(
    events: Events,
    items: List<String> = FRUIT,
    onSubmit: (() -> Unit)? = null,
) {
    var chosen by remember { mutableStateOf("") }
    Picker("Fruit", chosen, { rows(it, items, events) { fruit -> chosen = fruit } }, onSubmit = onSubmit)
}

private fun ComposeUiTest.field() = onNode(hasContentDescription("Fruit"))

private fun ComposeUiTest.press(key: Key) {
    field().performKeyInput { pressKey(key) }
    waitForIdle()
}

class PickerTest {
    @Test
    fun in_a_short_window_the_menu_leaves_the_field_in_sight() =
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    MoneyTheme {
                        Column {
                            Spacer(Modifier.height(170.dp))
                            Fruit(Events(), items = List(MAX_PICKER_OPTIONS) { "Item $it" })
                        }
                    }
                }
            }

            field().performClick()
            waitForIdle()

            val menu =
                onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).fetchSemanticsNode().boundsInWindow
            val field = field().fetchSemanticsNode().boundsInWindow
            assertTrue(!menu.overlaps(field), "the menu at $menu covers the field at $field")
        }

    @Test
    fun it_shows_its_rows_when_opened() =
        runComposeUiTest {
            setContent { MoneyTheme { Fruit(Events()) } }
            onNodeWithText("Apple").assertDoesNotExist()

            field().performClick()

            onNodeWithText("Apple").assertIsDisplayed()
            onNodeWithText(CREATE).assertIsDisplayed()
        }

    @Test
    fun typing_narrows_the_options_and_keeps_the_create_row() =
        runComposeUiTest {
            setContent { MoneyTheme { Fruit(Events()) } }

            field().performClick()
            field().performTextInput("an")

            onNodeWithText("Banana").assertIsDisplayed()
            onNodeWithText("Apple").assertDoesNotExist()
            onNodeWithText(CREATE).assertIsDisplayed()
        }

    @Test
    fun a_long_list_is_capped_and_scrolls_under_the_create_row() =
        runComposeUiTest {
            setContent { MoneyTheme { Fruit(Events(), items = List(MAX_PICKER_OPTIONS + 5) { "Item $it" }) } }

            field().performClick()
            onNodeWithText("5 more: type to narrow the list").performScrollTo()

            onNodeWithText("5 more: type to narrow the list").assertIsDisplayed()
            onNodeWithText(CREATE).assertIsDisplayed()
        }

    @Test
    fun enter_picks_the_first_match_of_the_typed_text() =
        runComposeUiTest {
            val events = Events()
            setContent { MoneyTheme { Fruit(events, onSubmit = { events.submitted++ }) } }

            field().performClick()
            field().performTextInput("an")
            press(Key.Enter)

            assertEquals("Banana", events.picked)
            assertEquals(0, events.submitted)
            onNodeWithText(CREATE).assertDoesNotExist()
        }

    @Test
    fun arrow_keys_move_through_the_rows() =
        runComposeUiTest {
            val events = Events()
            setContent { MoneyTheme { Fruit(events) } }

            field().performClick()
            press(Key.DirectionDown)
            onNodeWithText(CREATE).assertIsSelected()
            press(Key.DirectionDown)
            press(Key.DirectionDown)
            onNodeWithText("Banana").assertIsSelected()
            press(Key.DirectionUp)
            press(Key.Enter)

            assertEquals("Apple", events.picked)
            assertEquals(0, events.created)
        }

    @Test
    fun enter_on_a_closed_picker_submits() =
        runComposeUiTest {
            val events = Events()
            setContent { MoneyTheme { Fruit(events, onSubmit = { events.submitted++ }) } }

            field().performClick()
            press(Key.Escape)
            press(Key.Enter)

            assertEquals(1, events.submitted)
            assertEquals(null, events.picked)
        }

    @Test
    fun enter_in_a_form_is_the_menus_while_it_is_open_and_the_forms_after() =
        runComposeUiTest {
            val events = Events()
            setContent {
                MoneyTheme {
                    Form(PageAction("Save") { events.submitted++ }, onCancel = { events.cancelled++ }) { Fruit(events) }
                }
            }

            field().performClick()
            press(Key.DirectionUp)
            press(Key.Enter)

            assertEquals("Cherry", events.picked)
            assertEquals(0, events.submitted)

            press(Key.Enter)

            assertEquals(1, events.submitted)
        }

    @Test
    fun escape_closes_the_menu_and_not_the_dialog() =
        runComposeUiTest {
            val events = Events()
            setContent {
                MoneyTheme {
                    AppDialog("Dialog", onDismiss = { events.cancelled++ }) { Fruit(events) }
                }
            }

            field().performClick()
            onNodeWithText("Apple").assertIsDisplayed()
            press(Key.Escape)

            onNodeWithText("Apple").assertDoesNotExist()
            assertEquals(0, events.cancelled)
        }

    @Test
    fun a_button_opens_the_same_menu_with_a_box_to_search_in() =
        runComposeUiTest {
            val events = Events()
            setContent { MoneyTheme { PickerButton("Fruit", { rows(it, FRUIT, events) {} }) } }

            onNodeWithText("Fruit").performClick()
            field().performTextInput("ch")
            press(Key.Enter)

            assertEquals("Cherry", events.picked)
            onNodeWithText("Banana").assertDoesNotExist()
        }
}
