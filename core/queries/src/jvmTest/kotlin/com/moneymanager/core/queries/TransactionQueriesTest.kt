package com.moneymanager.core.queries

import com.moneymanager.core.db.withInMemoryLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransactionQueriesTest {
    private class World(
        val fixture: LedgerFixture,
        val account: Account,
        val shop: Account,
        val pound: Asset,
    ) {
        val queries = TransactionQueries(fixture.database)
        val filter = TransactionFilter(account = account.key)

        suspend fun pay(
            date: String,
            amount: String = "1",
        ) = fixture.transaction(date, Entry(account, pound, amount), Entry(shop, pound, "-$amount"))
    }

    /** Five payments of 1, one a day, so that ids are 1 to 5 and the balance after each is its id. */
    private fun fiveDays(block: suspend World.() -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                val fixture = LedgerFixture(database)
                val world = World(fixture, fixture.account("Current"), fixture.account("Shop"), fixture.asset("GBP"))
                for (day in 1..5) world.pay("2026-03-0$day")
                world.block()
            }
        }

    private fun TransactionPage.ids() = rows.map { it.id }

    private fun TransactionPage.balances() =
        rows.map {
            it.legs
                .first()
                .balanceAfter
                .toString()
        }

    @Test
    fun `the payments of a day are in the order of their times`() =
        fiveDays {
            val evening = fixture.transaction("2026-03-03", Entry(account, pound, "10"), Entry(shop, pound, "-10"), time = "18:00")
            val morning = fixture.transaction("2026-03-03", Entry(account, pound, "20"), Entry(shop, pound, "-20"), time = "09:00")
            // The one with only a date is before those with a time.
            val everything = queries.page(TransactionFilter(), 10)
            assertEquals(listOf(5L, 4, evening, morning, 3, 2, 1), everything.ids())
            val first = queries.page(filter, 3)
            val rest = queries.page(filter, 10, PageAnchor.Older(first.older!!))
            assertEquals(listOf(5L, 4, evening, morning, 3, 2, 1), first.ids() + rest.ids())
            assertEquals(listOf("35", "34", "33", "23", "3", "2", "1"), first.balances() + rest.balances())
            assertEquals(listOf(evening, morning), queries.page(filter, 2, PageAnchor.At(morning)).ids())
        }

    @Test
    fun `an account is in the order of its own dates`() =
        fiveDays {
            val bill = fixture.transaction("2026-03-01", Entry(shop, pound, "-100"), description = "Bill")
            fixture.leg(bill, Entry(account, pound, "100"), "2026-03-04")
            val own = queries.page(filter, 10)
            assertEquals(listOf(5L, bill, 4, 3, 2, 1), own.ids())
            assertEquals(listOf("105", "104", "4", "3", "2", "1"), own.balances())
            assertEquals("2026-03-01", own.rows[1].date)
            assertEquals(
                "2026-03-04",
                own.rows[1]
                    .legs
                    .first()
                    .date,
            )
            val older = queries.page(filter, 2, PageAnchor.At(bill))
            assertTrue(bill in older.ids())
        }

    @Test
    fun `pages follow the cursor to the end`() =
        fiveDays {
            val first = queries.page(filter, 2)
            val second = queries.page(filter, 2, PageAnchor.Older(first.older!!))
            val last = queries.page(filter, 2, PageAnchor.Older(second.older!!))
            assertEquals(listOf(5L, 4, 3, 2, 1), first.ids() + second.ids() + last.ids())
            assertEquals(listOf("5", "4", "3", "2", "1"), first.balances() + second.balances() + last.balances())
            assertNull(last.older)
        }

    @Test
    fun `the date range keeps both ends and places the first page`() =
        fiveDays {
            val range = filter.copy(from = LocalDate(2026, 3, 2), to = LocalDate(2026, 3, 4))
            val page = queries.page(range, 2)
            val rest = queries.page(range, 2, PageAnchor.Older(page.older!!))
            assertEquals(listOf(4L, 3), page.ids())
            assertEquals(listOf("4", "3"), page.balances())
            assertEquals(listOf(2L), rest.ids())
            assertNull(page.newer)
            assertNull(rest.older)
        }

    @Test
    fun `a page ending at the first date offers no empty older page`() =
        fiveDays {
            val page = queries.page(filter.copy(from = LocalDate(2026, 3, 4)), 2)
            assertEquals(listOf(5L, 4), page.ids())
            assertNull(page.older)
        }

    @Test
    fun `the newest page has nothing newer and an older one does`() =
        fiveDays {
            val first = queries.page(filter, 2)
            val second = queries.page(filter, 2, PageAnchor.Older(first.older!!))
            assertNull(first.newer)
            assertEquals(
                TransactionPosition(second.rows.first().date, start(second.rows.first().date), second.rows.first().id),
                second.newer,
            )
        }

    @Test
    fun `reading newer pages walks back to the newest row`() =
        fiveDays {
            val oldest = queries.page(filter, 2, PageAnchor.Older(TransactionPosition("2026-03-02", start("2026-03-02"), 2)))
            val newer = queries.page(filter, 2, PageAnchor.Newer(oldest.newer!!))
            val newest = queries.page(filter, 2, PageAnchor.Newer(newer.newer!!))
            assertEquals(listOf(1L), oldest.ids())
            assertEquals(listOf(3L, 2), newer.ids())
            assertEquals(listOf(5L, 4), newest.ids())
            assertEquals(listOf("5", "4"), newest.balances())
            assertNull(newest.newer)
            assertEquals(TransactionPosition("2026-03-04", start("2026-03-04"), 4), newest.older)
        }

    @Test
    fun `reading newer pages stops at the last date`() =
        fiveDays {
            val range = filter.copy(to = LocalDate(2026, 3, 3))
            val newer = queries.page(range, 3, PageAnchor.Newer(TransactionPosition("2026-03-01", start("2026-03-01"), 1)))
            assertEquals(listOf(3L, 2), newer.ids())
            assertNull(newer.newer)
        }

    @Test
    fun `a page from a later cursor than the last date only offers rows inside it`() =
        fiveDays {
            val range = filter.copy(to = LocalDate(2026, 3, 3))
            val page = queries.page(range, 2, PageAnchor.Older(TransactionPosition("2026-03-05", start("2026-03-05"), 5)))
            assertEquals(listOf(3L, 2), page.ids())
            assertNull(page.newer)
        }

    @Test
    fun `opening at a transaction centres it and offers both ways`() =
        fiveDays {
            val page = queries.page(filter, 3, PageAnchor.At(3))
            assertEquals(listOf(4L, 3, 2), page.ids())
            assertEquals(listOf("4", "3", "2"), page.balances())
            assertEquals(TransactionPosition("2026-03-04", start("2026-03-04"), 4), page.newer)
            assertEquals(TransactionPosition("2026-03-02", start("2026-03-02"), 2), page.older)
            assertEquals(listOf(5L, 4, 3), queries.page(filter, 3, PageAnchor.At(5)).ids())
            assertEquals(listOf(3L, 2, 1), queries.page(filter, 3, PageAnchor.At(1)).ids())
            assertFailsWith<IllegalArgumentException> {
                queries.page(filter.copy(to = LocalDate(2026, 3, 1)), 3, PageAnchor.At(3))
            }
            assertFailsWith<IllegalArgumentException> { queries.page(filter, 3, PageAnchor.At(99)) }
        }

    @Test
    fun `the list of all transactions pages the same way`() =
        fiveDays {
            val page = queries.page(limit = 2, anchor = PageAnchor.At(3))
            assertEquals(listOf(4L, 3), page.ids())
            assertEquals(listOf(5L), queries.page(limit = 2, anchor = PageAnchor.Newer(page.newer!!)).ids())
            assertEquals(listOf(2L, 1), queries.page(limit = 2, anchor = PageAnchor.Older(page.older!!)).ids())
            assertEquals(5L, queries.newest())
        }

    @Test
    fun `an asset keeps only its rows and its balance`() =
        fiveDays {
            val dollar = fixture.asset("USD")
            val id = fixture.transaction("2026-03-06", Entry(account, dollar, "7"), Entry(shop, dollar, "-7"))
            for (filtered in listOf(filter.copy(asset = dollar.key), TransactionFilter(asset = dollar.key))) {
                assertEquals(listOf(id), queries.page(filtered, 10).ids())
            }
            assertEquals(listOf(5L, 4), queries.page(filter.copy(asset = pound.key), 2).ids())
            val row = queries.page(filter, 1).rows.single()
            assertEquals(
                "7",
                row.legs
                    .first()
                    .balanceAfter
                    .toString(),
            )
            assertEquals(
                account.key,
                row.legs
                    .first()
                    .account.key,
            )
            assertNull(row.legs.last().balanceAfter)
        }

    @Test
    fun `an account that legs only name lists the same way`() =
        fiveDays {
            val unidentified = Account(0, "Unidentified")
            fixture.transaction("2026-03-06", Entry(account, pound, "-2"), Entry(unidentified, pound, "2"))
            fixture.transaction("2026-03-07", Entry(account, pound, "-3"), Entry(unidentified, pound, "3"))
            val named = TransactionFilter(account = unidentified.key)
            assertEquals(listOf("5", "2"), queries.page(named, 5).balances())
            assertEquals(listOf("2"), queries.page(named, 1, PageAnchor.At(6)).balances())
        }
}

/** Where a payment with only a date is in its day. */
private fun start(date: String): Long = LocalDate.parse(date).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
