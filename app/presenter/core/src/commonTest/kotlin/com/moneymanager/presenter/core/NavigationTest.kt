package com.moneymanager.presenter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

private data class Thing(
    val id: Int,
) : PageRef

class NavigationTest {
    private val accounts = Location(Place.ACCOUNTS)
    private val setUp = Location(Place.SET_UP)

    @Test
    fun it_starts_where_it_is_told_to_with_nowhere_to_go() {
        val start = Navigation(accounts)

        assertEquals(accounts, start.current)
        assertFalse(start.canGoBack)
        assertFalse(start.canGoForward)
    }

    @Test
    fun opening_a_page_can_be_gone_back_from() {
        val open = Navigation(accounts).open(setUp)

        assertEquals(setUp, open.current)
        assertTrue(open.canGoBack)
    }

    @Test
    fun opening_the_page_that_is_open_changes_nothing() {
        val open = Navigation(accounts).open(setUp)

        assertSame(open, open.open(setUp))
    }

    @Test
    fun going_back_leaves_the_way_forward() {
        val back = Navigation(accounts).open(setUp).back()

        assertEquals(accounts, back.current)
        assertFalse(back.canGoBack)
        assertTrue(back.canGoForward)
    }

    @Test
    fun going_back_at_the_start_changes_nothing() {
        val start = Navigation(accounts)

        assertSame(start, start.back())
    }

    @Test
    fun going_forward_returns_to_what_was_left() {
        val forward =
            Navigation(accounts)
                .open(setUp)
                .back()
                .forward()

        assertEquals(setUp, forward.current)
        assertFalse(forward.canGoForward)
    }

    @Test
    fun going_forward_with_nothing_ahead_changes_nothing() {
        val start = Navigation(accounts)

        assertSame(start, start.forward())
    }

    @Test
    fun opening_something_new_forgets_the_way_forward() {
        val other =
            Navigation(accounts)
                .open(setUp)
                .back()
                .open(Location(Place.PAY))

        assertFalse(other.canGoForward)
        assertEquals(accounts, other.back().current)
    }

    @Test
    fun closing_a_page_is_a_step_back_when_that_is_where_one_came_from() {
        val first = accounts.opened(0, Thing(1))

        val up = Navigation(accounts).open(first).up(first.closed(1))

        assertEquals(accounts, up.current)
        assertTrue(up.canGoForward)
    }

    @Test
    fun closing_a_page_reached_from_elsewhere_opens_what_is_under_it() {
        val page = accounts.opened(0, Thing(1))

        val up = Navigation(setUp).open(page).up(page.closed(1))

        assertEquals(accounts, up.current)
        assertEquals(page, up.back().current)
    }

    @Test
    fun a_page_opened_from_an_earlier_one_closes_what_was_beyond_it() {
        val deep = accounts.opened(0, Thing(1)).opened(1, Thing(2)).opened(2, Thing(3))

        assertEquals(listOf<PageRef>(Thing(1), Thing(4)), deep.opened(1, Thing(4)).path)
        assertEquals(listOf<PageRef>(Thing(1)), deep.closed(2).path)
    }
}
