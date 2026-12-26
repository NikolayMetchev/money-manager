package com.moneymanager.pages.sources

import com.moneymanager.core.queries.RowFilter
import com.moneymanager.core.queries.SourceRequest
import com.moneymanager.core.queries.SourceState
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val CURRENT =
    statement(
        "current.csv",
        "20260301,Corner shop,-8.40,100.00,Current,20000002",
        "20260302,Bakery,-2.00,98.00,Current,20000002",
    )

/** Both statements, added. */
private suspend fun Sources.added() {
    val report = report { runs.addFiles(listOf(SAVINGS, CURRENT)) }
    report { report.confirm.press() }
}

private fun names(groups: List<SourceGroup>) = groups.flatMap { group -> group.lines.map { it.name } }

class ListTest {
    @Test
    fun `the list is narrowed by account and days and kind and state`() =
        sources {
            added()
            val list = pages.list()
            val account = list.accounts.single().id

            assertEquals(2, names(sourceGroups(list, filter = SourceFilter(account = account))).size)
            assertEquals(emptyList(), sourceGroups(list, filter = SourceFilter(account = account + 1000)))
            assertEquals(emptyList(), sourceGroups(list, filter = SourceFilter(owner = -1)))
            val march = SourceFilter(from = LocalDate(2026, 3, 1), to = LocalDate(2026, 3, 31))
            assertEquals(listOf("current.csv"), names(sourceGroups(list, filter = march)))
            val kinds = SourceFilter(types = setOf(SourceType.CSV, SourceType.PDF))
            assertEquals(2, names(sourceGroups(list, filter = kinds)).size)
            assertEquals(emptyList(), sourceGroups(list, filter = SourceFilter(types = setOf(SourceType.PDF))))
            val read = list.sources.mapNotNull { it.strategy }.toSet()
            assertEquals(2, names(sourceGroups(list, filter = SourceFilter(strategies = read))).size)
            assertEquals(emptyList(), sourceGroups(list, filter = SourceFilter(strategies = setOf(""))))
            assertEquals(listOf("savings.csv"), names(sourceGroups(list, "SAVING")))
            assertEquals(listOf("current.csv"), names(sourceGroups(list, "cur", SourceFilter(types = setOf(SourceType.CSV)))))
            assertEquals(2, names(sourceGroups(list)).size)
            assertEquals(emptyList(), sourceGroups(list, filter = SourceFilter(state = ListState.REMOVED)))
            assertEquals("2 files", sourceGroups(list).single().count)
            // What was kept of a filter may name what is gone.
            assertEquals(SourceFilter(), SourceFilter(account = -1, owner = -1, strategies = setOf("Gone")).stillIn(list))
        }

    @Test
    fun `the days filter keeps what overlaps the days and either end may be left open`() =
        sources {
            added()
            val list = pages.list()
            val current = list.sources.single { it.name == "current.csv" }
            val first = LocalDate.parse(current.firstDate!!.take(10))
            val last = LocalDate.parse(current.lastDate!!.take(10))
            val before = first.minus(1, DateTimeUnit.DAY)
            val after = last.plus(1, DateTimeUnit.DAY)

            fun keeps(
                from: LocalDate? = null,
                to: LocalDate? = null,
            ) = "current.csv" in names(sourceGroups(list, filter = SourceFilter(from = from, to = to)))

            assertTrue(keeps(from = before, to = after))
            assertTrue(keeps(from = before, to = first))
            assertTrue(keeps(from = last, to = after))
            assertTrue(keeps(from = before))
            assertTrue(keeps(to = after))
            assertFalse(keeps(from = after))
            assertFalse(keeps(to = before))
        }

    @Test
    fun `the days filter keeps a source that was never added`() =
        sources {
            report { runs.addFiles(listOf(SAVINGS)) }
            val before = SourceFilter(to = LocalDate(2000, 1, 1))
            assertEquals(listOf("savings.csv"), names(sourceGroups(pages.list(), filter = before)))
        }

    @Test
    fun `several sources are removed and restored together`() =
        sources {
            added()
            val ids =
                pages
                    .list()
                    .sources
                    .map { it.id }
                    .toSet()
            val chosen = chosenSources(pages.list(), ids)
            assertEquals(2, chosen.remove.size)
            assertEquals(emptySet(), chosen.restore)

            val removing = report { runs.remove(chosen.remove) }
            assertEquals("What removing them will do", removing.title)
            report { removing.confirm.press() }
            assertTrue(pages.list().sources.all { it.state == SourceState.REMOVED })

            val removed = chosenSources(pages.list(), ids)
            val restoring = report { runs.restore(removed.restore) }
            assertEquals("What restoring them will do", restoring.title)
            report { restoring.confirm.press() }
            assertTrue(pages.list().sources.all { it.state == SourceState.IN_USE })
        }

    @Test
    fun `the rows of a file are filtered by what became of them and by words`() =
        sources {
            added()
            val source =
                pages
                    .list()
                    .sources
                    .single { it.name == "current.csv" }
                    .id

            assertEquals(2, pages.rows(source, 10).size)
            assertEquals(2, pages.rows(source, 10, RowFilter.PAYMENT).size)
            assertEquals(emptyList(), pages.rows(source, 10, RowFilter.UNREAD))
            assertEquals(emptyList(), pages.rows(source, 10, RowFilter.NOTHING))
            assertEquals(emptyList(), pages.rows(source, 10, RowFilter.WAITING))
            val bakery = pages.rows(source, 10, words = "BAKE").single()
            assertNotNull(bakery.transaction)
            assertEquals(listOf(ContentView.ROWS), pages.views(source))
        }

    @Test
    fun `a whole answer is laid out with when it was asked and how long it took`() {
        val asked = Instant.parse("2026-07-01T10:00:00Z")
        val line =
            requestLine(
                SourceRequest(
                    "GET",
                    "https://bank.example/payments",
                    """{"items":[{"id":"a"}]}""",
                    asked,
                    Instant.parse("2026-07-01T10:00:00.250Z"),
                    listOf("accept" to "application/json"),
                ),
            )
        assertEquals("GET https://bank.example/payments", line.title)
        assertTrue("250 ms" in line.about, line.about)
        assertEquals(listOf("accept: application/json"), line.headers)
        assertTrue(line.answer.size > 4, line.answer.toString())
    }

    @Test
    fun `an answer that is not JSON or is very long is cut into lines`() {
        val line = requestLine(SourceRequest("GET", "https://bank.example", "x".repeat(500)))
        assertEquals(listOf(200, 200, 100), line.answer.map { it.length })
        assertTrue("not answered" in line.about)
    }
}
