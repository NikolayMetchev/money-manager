package com.moneymanager.presenter.checks

import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.entities
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.test.database.onTestDevice
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.moneymanager.domain.model.Standing as LineStanding

private val AGREEING =
    file(
        "bank",
        listOf(
            record("2025-12-31", "Gift", line(CURRENT, "100", LineStanding.Own), line("Gift", "-100")),
            balance("2026-01-01", "100"),
            payment("2026-02-01", "Shop", "10"),
            balance("2026-03-01", "90"),
        ),
    )

/** The second statement leaves out the 24 to the cinema that we have. */
private val DIFFERING =
    file(
        "bank",
        listOf(
            balance("2026-01-01", "100"),
            payment("2026-01-31", "Shop", "10"),
            balance("2026-01-31", "90"),
            payment("2026-02-20", "Cinema", "24"),
            payment("2026-02-21", "Cafe", "5"),
            balance("2026-02-28", "85"),
        ),
    )

class BalancePagesTest {
    private suspend fun ChecksPages.only(): BalancePage {
        val line =
            balances(emptySet())
                .part.lines
                .single()
        return assertNotNull(balance(line.ref as BalanceCheckRef))
    }

    @Test
    fun `an account that agrees is listed as agreeing and keeps its balances folded`() =
        pages(AGREEING) { pages, _ ->
            val line =
                pages
                    .balances(emptySet())
                    .part.lines
                    .single()
            assertTrue(line.agrees)
            assertEquals("Agrees until 1 March 2026", line.about)
            val page = pages.only()
            assertEquals(listOf(Standing.AGREES), page.verdict.map { it.standing })
            assertEquals(2, page.agreeing.size)
            assertTrue(page.breaks.isEmpty())
        }

    @Test
    fun `a person sees the statement balances of their own accounts`() =
        pages(AGREEING) { pages, database ->
            val current = database.entities(EntityKind.ACCOUNT).single { it.name == CURRENT }.id
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", NOW.onTestDevice())
            val sam = database.createEntity(EntityKind.PERSON, "Sam Elm", NOW.onTestDevice())
            database.addEntityFacts(current, listOf(TypedFact.Owner(jo)), NOW.onTestDevice())

            assertEquals(
                1,
                pages
                    .balances(setOf(jo))
                    .part.lines.size,
            )
            assertEquals(
                0,
                pages
                    .balances(setOf(sam))
                    .part.lines.size,
            )
        }

    @Test
    fun `a break lies between the last right and the first wrong statement with its payments`() =
        pages(DIFFERING) { pages, _ ->
            val line =
                pages
                    .balances(emptySet())
                    .part.lines
                    .single()
            assertEquals("24 off", line.says)
            assertEquals("Changes after 31 January 2026", line.about)
            val page = pages.only()
            assertEquals(
                listOf(
                    "100 GBP is unreconciled, unless it held that before 1 January 2026, the first day that we know of.",
                    "Since 28 February 2026 we have 24 GBP less than they say besides.",
                ),
                page.verdict.map { it.says },
            )
            val broken = page.breaks.single()
            assertEquals(listOf("Paid Cinema", "Paid Cafe"), broken.rows.map { it.description })
            assertEquals(listOf("66", "61"), broken.rows.map { it.after })
            assertEquals("Without Paid Cinema, 24 GBP, it would agree", broken.findings.single().says)
            assertNotNull(broken.from.line)
        }

    @Test
    fun `a break with many payments shows the first and last ten and the rest in parts`() =
        pages(
            file(
                "bank",
                listOf(balance("2026-01-01", "1000")) +
                    (2..131).map { payment(day(it), "Shop $it", "1") } +
                    // The second statement leaves out 7, which one payment of ours in the middle moved.
                    payment(day(60), "Cinema", "7") +
                    balance("2026-06-01", "870"),
            ),
        ) { pages, _ ->
            val ref =
                pages
                    .balances(emptySet())
                    .part.lines
                    .single()
                    .ref as BalanceCheckRef
            val broken = assertNotNull(pages.balance(ref)).breaks.single()

            assertEquals(10, broken.rows.size)
            assertEquals(111, broken.between)
            assertEquals(10, broken.last.size)
            assertEquals("Without Paid Cinema, 7 GBP, it would agree", broken.findings.first().says)
            assertEquals("Paid Shop 131", broken.last.last().description)
            assertEquals("863", broken.last.last().after)

            val more = assertNotNull(pages.balance(ref, BalanceShown(between = mapOf(broken.key to BETWEEN_PART)))).breaks.single()
            assertEquals(110, more.rows.size)
            assertEquals(11, more.between)
            assertTrue(more.rows.all { it.description.isNotEmpty() })
            assertEquals(broken.last, more.last)

            val all = assertNotNull(pages.balance(ref, BalanceShown(between = mapOf(broken.key to 2 * BETWEEN_PART)))).breaks.single()
            assertEquals(131, all.rows.size)
            assertEquals(0, all.between)
            assertTrue(all.last.isEmpty())
        }

    @Test
    fun `balances that agree are read in parts with the newest first`() =
        pages(file("bank", (1..60).map { balance(day(it), "100") })) { pages, _ ->
            val ref =
                pages
                    .balances(emptySet())
                    .part.lines
                    .single()
                    .ref as BalanceCheckRef
            val page = assertNotNull(pages.balance(ref))

            assertEquals(60, page.agreeingCount)
            assertEquals(AGREEING_PART, page.agreeing.size)
            assertEquals("Statement of 1 March 2026", page.agreeing.first().title)
            assertEquals(60, assertNotNull(pages.balance(ref, BalanceShown(agreeing = 2 * AGREEING_PART))).agreeing.size)
        }

    /** The [number]th day of 2026. */
    private fun day(number: Int): String = LocalDate(2026, 1, 1).plus(number - 1, DateTimeUnit.DAY).toString()

    @Test
    fun `what an account held before the first day is said and is not a break`() =
        pages(file("bank", listOf(payment("2026-01-10", "Shop", "10"), balance("2026-02-01", "110")))) { pages, _ ->
            val page = pages.only()
            assertTrue(page.breaks.isEmpty())
            assertEquals(
                "120 GBP is unreconciled, unless it held that before 10 January 2026, the first day that we know of.",
                page.verdict.single().says,
            )
            assertTrue(page.unreconciled)
            val line =
                pages
                    .balances(emptySet())
                    .part.lines
                    .single()
            assertEquals("120 unreconciled", line.says)
        }

    @Test
    fun `an amount of ours that is there twice is named`() =
        pages(
            file(
                "bank",
                listOf(
                    balance("2026-01-01", "100"),
                    payment("2026-01-10", "Cafe", "4"),
                    payment("2026-01-10", "Cafe", "4"),
                    balance("2026-01-31", "96"),
                ),
            ),
        ) { pages, _ ->
            val broken = pages.only().breaks.single()
            assertEquals("Paid Cafe, 4 GBP, is there twice", broken.findings.single().says)
        }

    @Test
    fun `breaks that cancel are counted and said to agree again`() =
        pages(
            file(
                "bank",
                listOf(
                    balance("2026-01-01", "0"),
                    balance("2026-01-31", "-5"),
                    balance("2026-02-28", "0"),
                ),
            ),
        ) { pages, _ ->
            val line =
                pages
                    .balances(emptySet())
                    .part.lines
                    .single()
            assertEquals("2 breaks that cancel", line.says)
            assertEquals("Agrees until 1 January 2026", line.about)
            assertEquals(
                listOf("It agrees with its statements until 1 January 2026.", "It agrees again since 28 February 2026."),
                pages.only().verdict.map { it.says },
            )
        }

    @Test
    fun `accounts that no statement states a balance for are counted`() =
        pages(AGREEING, file("other", listOf(record("2026-02-02", "Interest", line("Saver", "1", LineStanding.Own), line("Bank", "-1"))))) {
            pages,
            _,
            ->
            assertEquals(listOf("Saver"), pages.unchecked(emptySet()).map { it.title })
            assertEquals(1, pages.balances(emptySet()).unchecked)
        }
}
