package com.moneymanager.ui.foundation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.PersonChoice
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.SearchRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Words
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

private data class Item(
    val id: Int,
) : PageRef

/** A list of two items in Accounts, each with a page that leads on to the next one. */
private class Items(
    private val saved: () -> String = { "" },
) : Screens {
    override fun list(place: Place): PaneContent? =
        if (place == Place.ACCOUNTS) {
            {
                val result by readCached("items.list") { saved() }
                ReadContent(result) {
                    PageColumn {
                        Words("The list $it")
                        TextAction(PageAction("Open one") { open(Item(1)) })
                        TextAction(PageAction("Open two") { open(Item(2)) })
                        Words("For ${people.sorted()}, chosen ${chosen ?: "nothing"}")
                    }
                }
            }
        } else {
            null
        }

    override fun page(ref: PageRef): PaneContent? =
        if (ref == SearchRef) {
            { Words("Searching") }
        } else {
            (ref as? Item)?.let { item ->
                {
                    PageColumn {
                        Words("Page ${item.id}")
                        back?.let { TextAction(PageAction("Back from ${item.id}", run = it.run)) }
                        TextAction(PageAction("On from ${item.id}") { open(Item(item.id * 10)) })
                    }
                }
            }
        }
}

class AppFrameTest {
    private val people = listOf(PersonChoice(1, "Jo", favourite = true), PersonChoice(2, "Sam", favourite = false))

    @Test
    fun to_do_shows_progress_until_the_badge_count_is_ready() =
        runComposeUiTest {
            val peopleRead = CompletableDeferred<List<PersonChoice>>()
            val count = CompletableDeferred<Int>()
            val filters = mutableListOf<Set<Long>>()
            val screens =
                object : Screens {
                    override suspend fun counts(people: Set<Long>): Map<Place, Int> {
                        filters += people
                        return mapOf(Place.TO_DO to count.await())
                    }
                }
            setContent { AppFrame(listOf(screens), people = { peopleRead.await() }) }

            onNodeWithContentDescription("Counting To do items").assertIsDisplayed()
            runOnIdle { assertEquals(emptyList(), filters) }
            peopleRead.complete(people)
            runOnIdle { assertEquals(listOf(setOf(1L)), filters) }
            count.complete(7)
            waitForIdle()
            onNodeWithContentDescription("Counting To do items").assertDoesNotExist()
            onNodeWithText("7").assertIsDisplayed()
        }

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

    @Test
    fun a_window_shows_a_list_and_a_page_side_by_side_and_never_more_than_two() =
        runComposeUiTest {
            setContent { Box(Modifier.size(1000.dp, 640.dp)) { AppFrame(listOf(Items()), Place.ACCOUNTS) } }

            onNodeWithText("Open one").performClick()
            onNodeWithText("Page 1").assertIsDisplayed()
            onNodeWithText("For [], chosen Item(id=1)").assertIsDisplayed()
            onNodeWithText("Back from 1").assertDoesNotExist()

            onNodeWithText("On from 1").performClick()
            onNodeWithText("Page 1").assertIsDisplayed()
            onNodeWithText("Page 10").assertIsDisplayed()
            onNodeWithText("Open one").assertDoesNotExist()

            onNodeWithText("Back from 1").performClick()
            onNodeWithText("Open one").assertIsDisplayed()
            onNodeWithText("Page 10").assertDoesNotExist()
        }

    @Test
    fun another_row_of_the_list_takes_the_place_of_the_page_beside_it() =
        runComposeUiTest {
            setContent { Box(Modifier.size(1000.dp, 640.dp)) { AppFrame(listOf(Items()), Place.ACCOUNTS) } }

            onNodeWithText("Open one").performClick()
            onNodeWithText("Open two").performClick()

            onNodeWithText("Page 2").assertIsDisplayed()
            onNodeWithText("Page 1").assertDoesNotExist()
        }

    @Test
    fun a_phone_shows_one_after_the_other_and_goes_back() =
        runComposeUiTest {
            setContent { Box(Modifier.size(375.dp, 640.dp)) { AppFrame(listOf(Items()), Place.ACCOUNTS) } }

            onNodeWithText("Open one").performClick()
            onNodeWithText("Open one").assertDoesNotExist()
            onNodeWithText("Page 1").assertIsDisplayed()

            onNodeWithText("Back from 1").performClick()
            onNodeWithText("Open one").assertIsDisplayed()
        }

    @Test
    fun ctrl_with_k_opens_search_from_a_page_and_back_returns_to_it() =
        runComposeUiTest {
            setContent { Box(Modifier.size(375.dp, 640.dp)) { AppFrame(listOf(Items()), Place.ACCOUNTS) } }
            onNodeWithText("Open one").performClick()

            onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
            onNodeWithText("Searching").assertIsDisplayed()

            // Asking again while it is open opens no second one, so one step back is enough.
            onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.F) } }
            onRoot().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionLeft) } }
            onNodeWithText("Page 1").assertIsDisplayed()
        }

    @Test
    fun alt_with_an_arrow_goes_back_and_forward() =
        runComposeUiTest {
            setContent { Box(Modifier.size(375.dp, 640.dp)) { AppFrame(listOf(Items()), Place.ACCOUNTS) } }
            onNodeWithText("Open one").performClick()

            onRoot().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionLeft) } }
            onNodeWithText("Open one").assertIsDisplayed()

            onRoot().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionRight) } }
            onNodeWithText("Page 1").assertIsDisplayed()
        }

    @Test
    fun a_phone_opens_the_other_places_from_more() =
        runComposeUiTest {
            setContent { Box(Modifier.size(375.dp, 640.dp)) { AppFrame(opensWith = Place.ACCOUNTS) } }
            onNodeWithText(Place.SOURCES.title).assertDoesNotExist()

            onNodeWithText("More").performClick()
            onNodeWithText(Place.SOURCES.title).performClick()

            onNodeWithText(Place.SOURCES.question).assertIsDisplayed()
            onNodeWithText("More").assertIsDisplayed()
        }

    @Test
    fun an_open_page_is_read_again_after_a_save() =
        runComposeUiTest {
            var saved = "before"
            val changes = MutableStateFlow("1")
            setContent { AppFrame(listOf(Items { saved }), Place.ACCOUNTS, changes = changes) }
            onNodeWithText("The list before").assertIsDisplayed()

            saved = "after"
            changes.value = "2"

            onNodeWithText("The list after").assertIsDisplayed()
        }

    @Test
    fun returning_to_a_page_reuses_its_read_until_the_ledger_changes() =
        runComposeUiTest {
            var reads = 0
            val changes = MutableStateFlow("1")
            val screens = listOf(Items { (++reads).toString() })
            setContent { AppFrame(screens, Place.ACCOUNTS, changes = changes) }
            onNodeWithText("The list 1").assertIsDisplayed()

            onNodeWithText(Place.CHECKS.title).performClick()
            onNodeWithText(Place.ACCOUNTS.title).performClick()
            onNodeWithText("The list 1").assertIsDisplayed()
            runOnIdle { assertEquals(1, reads) }

            onNodeWithText(Place.CHECKS.title).performClick()
            changes.value = "2"
            onNodeWithText(Place.ACCOUNTS.title).performClick()
            onNodeWithText("The list 2").assertIsDisplayed()
        }

    @Test
    fun a_read_that_fails_says_why_and_can_be_tried_again() =
        runComposeUiTest {
            var broken = true
            setContent { AppFrame(listOf(Items { if (broken) error("no such table: thing") else "back" }), Place.ACCOUNTS) }
            onNodeWithText("This part of the database could not be read").assertIsDisplayed()
            onNodeWithText("no such table: thing").assertIsDisplayed()

            broken = false
            onNodeWithText("Try again").performClick()

            onNodeWithText("The list back").assertIsDisplayed()
        }

    @Test
    fun the_filter_by_person_starts_with_the_favourites_and_says_what_is_chosen() =
        runComposeUiTest {
            val chosen = mutableListOf<Set<Long>>()
            setContent {
                AppFrame(listOf(Items()), Place.ACCOUNTS, people = { people }, onPeople = { chosen += it })
            }
            onNodeWithText("For [1], chosen nothing").assertIsDisplayed()

            onNodeWithText("Jo").performClick()
            onNodeWithText("Everyone").performClick()

            onNodeWithText("For [], chosen nothing").assertIsDisplayed()
            assertEquals(listOf(emptySet()), chosen)
        }

    @Test
    fun the_filter_by_person_is_only_shown_where_it_applies() =
        runComposeUiTest {
            setContent { AppFrame(opensWith = Place.ACCOUNTS, people = { people }, rememberedPeople = setOf(2L)) }
            onNodeWithText("Sam").assertIsDisplayed()

            onNodeWithText(Place.SOURCES.title).performClick()

            onNodeWithText("Sam").assertDoesNotExist()
            onNodeWithContentDescription("Back").assertDoesNotExist()
        }

    @Test
    fun a_startup_tour_goes_to_each_place_and_says_when_it_was_shown() =
        runComposeUiTest {
            val shown = mutableListOf<Place>()
            var done = false
            val tour = StartupTour(listOf(Place.ACCOUNTS), { place, _ -> shown += place }) { done = true }

            setContent {
                CompositionLocalProvider(LocalStartupTour provides tour) { AppFrame(listOf(Items()), Place.SOURCES) }
            }

            waitUntil(timeoutMillis = 10_000) { done }
            assertEquals(listOf(Place.ACCOUNTS), shown)
            onNodeWithText("Open one").assertIsDisplayed()
        }
}
