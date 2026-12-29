package com.moneymanager.presenter.checks

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.figure
import com.moneymanager.query.CheckQueries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val BANK = file("bank", listOf(payment("2026-03-01", "Shop", "40"), payment("2026-03-04", "Garden", "7")))

private val OTHER =
    koinly(
        payment("2026-03-01", "Shop", "40"),
        payment("2026-03-05", "Cafe", "8"),
    )

class ComparisonPagesTest {
    private suspend fun ChecksPages.page() = assertNotNull(comparison(KOINLY, emptySet()))

    private fun ComparisonPage.count(bucket: ComparisonBucket): Int = buckets.firstOrNull { it.key.bucket == bucket }?.count ?: 0

    private suspend fun ChecksPages.rows(bucket: ComparisonBucket): List<EventRow> = rows(KOINLY, emptySet(), BucketKey(bucket), 100)

    private suspend fun confirm(outcome: SaveOutcome<Preview>) {
        if (outcome is SaveOutcome.Asks) {
            assertIs<SaveOutcome.Saved<Preview>>(outcome.confirm())
        } else {
            assertEquals(
                SaveOutcome.Saved(),
                outcome,
            )
        }
    }

    private suspend fun ChecksPages.onlyTheirs(): ComparedEventRef = rows(ComparisonBucket.ONLY_THEIRS).single().ref as ComparedEventRef

    @Test
    fun `what only one side has comes first and what agrees is counted`() =
        pages(BANK, OTHER) { pages, _ ->
            val line = pages.comparisons(emptySet()).lines.single()
            assertEquals("2 differ", line.says)
            val page = pages.page()
            assertEquals("1 only they have, 1 only we have.", page.says)
            assertEquals(1, page.count(ComparisonBucket.TO_THE_SECOND))
            assertEquals(listOf("Paid Cafe"), pages.rows(ComparisonBucket.ONLY_THEIRS).map { it.title })
            assertEquals(listOf("Paid Garden"), pages.rows(ComparisonBucket.ONLY_OURS).map { it.title })
        }

    @Test
    fun `an ignored event can be taken back`() =
        pages(BANK, OTHER) { pages, _ ->
            val event = pages.onlyTheirs()
            confirm(pages.ignore(listOf(event.record)))
            assertEquals(1, pages.page().count(ComparisonBucket.IGNORED))
            assertEquals(0, pages.page().count(ComparisonBucket.ONLY_THEIRS))
            val row = pages.rows(ComparisonBucket.IGNORED).single()
            confirm(pages.undo((row.deeds.single() as RowDeed.Undo).decisions))
            assertEquals(1, pages.page().count(ComparisonBucket.ONLY_THEIRS))
        }

    @Test
    fun `counting one of theirs shows what it changes before it does`() =
        pages(BANK, OTHER) { pages, database ->
            val event = pages.onlyTheirs()
            val outcome = pages.count(listOf(event.record), emptyMap())
            assertTrue(outcome is SaveOutcome.Asks)
            assertEquals(1, pages.page().count(ComparisonBucket.ONLY_THEIRS))
            assertIs<SaveOutcome.Saved<Preview>>(outcome.confirm())
            assertEquals(1, pages.page().count(ComparisonBucket.COUNTED))
            assertEquals(0, pages.page().count(ComparisonBucket.ONLY_THEIRS))
            assertTrue(CheckQueries(database).comparison(KOINLY).adopted.isNotEmpty())
        }

    @Test
    fun `a person says that two are the same and later that they are not`() =
        pages(BANK, koinly(payment("2026-03-01", "Shop", "40"), payment("2026-03-05", "Cafe", "6"))) { pages, _ ->
            val event = pages.onlyTheirs()
            val page = assertNotNull(pages.event(KOINLY, event.record, emptySet()))
            val ours = page.near.single()
            assertEquals("1 GBP too much is chosen.", selectionSays(page, listOf(ours)))
            confirm(pages.sameEvent(listOf(event.record), listOf(ours.transaction), true))
            assertEquals(1, pages.page().count(ComparisonBucket.SAID))
            val row = pages.rows(ComparisonBucket.SAID).single()
            assertTrue(row.note.startsWith("You said that these are the same"), row.note)
            confirm(pages.undo((row.deeds.single() as RowDeed.Undo).decisions))
            assertEquals(0, pages.page().count(ComparisonBucket.SAID))
        }

    @Test
    fun `not the same keeps a nearly agreeing pair apart and says so on the event`() =
        pages(BANK, koinly(payment("2026-03-01", "Shop", "40"), payment("2026-03-05", "Garden", "7"))) { pages, _ ->
            val row = pages.rows(ComparisonBucket.NEARLY).single()
            assertEquals("1 day apart", row.note)
            val deed = row.deeds.filterIsInstance<RowDeed.NotTheSame>().single()
            confirm(pages.sameEvent(deed.records, deed.transactions, false))
            val event = pages.onlyTheirs()
            val page = assertNotNull(pages.event(KOINLY, event.record, emptySet()))
            assertTrue(
                page.said
                    .single()
                    .words
                    .startsWith("You said that it isn't"),
                page.said.single().words,
            )
        }

    @Test
    fun `an account of theirs that nothing names is asked about and linked`() =
        pages(BANK, koinly(payment("2026-03-05", "Shop", "8").renamed("Exchanges / Current"))) { pages, _ ->
            val whose = pages.page().whose.single()
            assertEquals("Exchanges / Current", whose.name)
            assertEquals(CURRENT, whose.suggested?.name)
            confirm(pages.link(KOINLY, mapOf(whose.name to AnswerAccount.Known(assertNotNull(whose.suggested).id))))
            val page = pages.page()
            assertTrue(page.whose.isEmpty())
            assertEquals("by you, 10 December 2026", page.links.first { it.name == whose.name }.says)
            assertEquals(1, page.count(ComparisonBucket.ONLY_THEIRS))
        }

    @Test
    fun `saying that a nearly agreeing pair is right keeps it as said`() =
        pages(BANK, koinly(payment("2026-03-01", "Shop", "40"), payment("2026-03-05", "Garden", "7"))) { pages, _ ->
            val deed =
                pages
                    .rows(ComparisonBucket.NEARLY)
                    .single()
                    .deeds
                    .filterIsInstance<RowDeed.ItsRight>()
                    .single()
            confirm(pages.sameEvent(deed.records, deed.transactions, true))
            assertEquals(1, pages.page().count(ComparisonBucket.SAID))
            assertEquals(0, pages.page().count(ComparisonBucket.NEARLY))
        }

    @Test
    fun `an event is listed once with all of its amounts under our account and month`() =
        pages(BANK, koinly(payment("2026-03-01", "Shop", "40"), payment("2026-04-05", "Shop", "8"))) { pages, _ ->
            val group =
                pages
                    .page()
                    .buckets
                    .first { it.key.bucket == ComparisonBucket.ONLY_THEIRS }
                    .groups
            assertEquals(1, group.sumOf { it.count })
            val month = group.single().months.single()
            assertTrue(month.title.startsWith("April 2026"), month.title)
            val row = pages.rows(KOINLY, emptySet(), month.key, 10).single()
            assertEquals("Paid Shop", row.title)
        }

    @Test
    fun `a month of theirs is ignored at once`() =
        pages(BANK, koinly(payment("2026-03-05", "Shop", "8"), payment("2026-03-06", "Shop", "9"))) { pages, _ ->
            val records = pages.rows(ComparisonBucket.ONLY_THEIRS).map { (it.ref as ComparedEventRef).record }
            assertEquals(2, records.size)
            confirm(pages.ignore(records))
            assertEquals(2, pages.page().count(ComparisonBucket.IGNORED))
        }

    @Test
    fun `two of theirs can be one account of ours and each other can be made`() =
        pages(
            BANK,
            koinly(
                payment("2026-03-05", "Cafe", "8").renamed("Wallet one"),
                payment("2026-03-06", "Cafe", "9").renamed("Wallet two"),
            ),
        ) { pages, _ ->
            val current = assertNotNull(pages.page().accounts.firstOrNull { it.name == CURRENT })
            confirm(
                pages.link(
                    KOINLY,
                    mapOf(
                        "Wallet one" to AnswerAccount.Known(current.id),
                        "Wallet two" to AnswerAccount.Known(current.id),
                        "Cafe" to AnswerAccount.New("Cafe"),
                    ),
                ),
            )
            val page = pages.page()
            assertTrue(page.whose.isEmpty())
            assertEquals(2, page.links.count { it.account == CURRENT && it.name.startsWith("Wallet") })
            assertNotNull(page.accounts.firstOrNull { it.name == "Cafe" })
        }

    @Test
    fun `an account of theirs that is not linked is asked for before the event is counted`() =
        pages(BANK, koinly(payment("2026-03-01", "Shop", "40"), payment("2026-03-05", "Cafe", "8"))) { pages, database ->
            val event = pages.onlyTheirs()
            val page = assertNotNull(pages.event(KOINLY, event.record, emptySet()))
            val line = page.unlinked.single()
            assertEquals("Cafe", line.theirs)
            val shop = assertNotNull(page.accounts.firstOrNull { it.name == "Shop" })
            confirm(pages.count(listOf(event.record), mapOf(line.line to shop.id)))
            assertEquals(1, pages.page().count(ComparisonBucket.COUNTED))
            assertTrue(CheckQueries(database).comparison(KOINLY).adopted.isNotEmpty())
        }

    @Test
    fun `what is chosen is added up for each asset`() {
        val page =
            EventPage(
                KOINLY,
                1,
                "Trade",
                "",
                emptyList(),
                1,
                emptyList(),
                mapOf("ADA" to "-1", "ETH" to "2"),
                mapOf("ADA" to 0, "ETH" to 0),
                emptyList(),
                emptyList(),
                partly = false,
                ignorable = true,
                countable = true,
                emptyList(),
            )
        val chosen =
            listOf(
                NearLine(1, 1, "", "", "", figure(BigDecimal("-1"), "ADA"), "-1", "ADA", null, false, 1, 1, "", ""),
                NearLine(2, 2, "", "", "", figure(BigDecimal("1.5"), "ETH"), "1.5", "ETH", null, false, 1, 1, "", ""),
            )
        assertEquals("1 of 1 ADA. It adds up. 0.5 ETH is missing.", selectionSays(page, chosen))
    }

    @Test
    fun `the suggested account is the closest and none is taken from a tie`() {
        val ours = mapOf(1L to "Binance", 2L to "Coinbase Pro", 3L to "Coinbase One")
        assertEquals("Binance", suggestedAccount("Exchanges / Binance", ours)?.name)
        assertEquals("Binance", suggestedAccount("binance spot", ours)?.name)
        assertNull(suggestedAccount("Coinbase", ours))
        assertNull(suggestedAccount("Kraken", ours))
    }

    @Test
    fun `an unlinked account can be marked as none of ours`() =
        pages(BANK, koinly(payment("2026-03-05", "Shop", "8").renamed("Other wallet"))) { pages, _ ->
            val name =
                pages
                    .page()
                    .whose
                    .single()
                    .name
            confirm(pages.noneOfOurs(KOINLY, name))
            assertTrue(pages.page().whose.none { it.name == name })
            assertTrue(pages.page().links.any { it.name == name && it.account == null })
        }
}
