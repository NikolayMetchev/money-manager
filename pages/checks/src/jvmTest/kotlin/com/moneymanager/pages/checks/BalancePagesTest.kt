package com.moneymanager.pages.checks

import com.moneymanager.pages.frame.BalanceCheckRef
import com.moneymanager.pages.parts.Standing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.moneymanager.core.model.Standing as LineStanding

private val AGREEING =
    file(
        "bank",
        listOf(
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
            assertEquals(listOf(Standing.AGREES, Standing.UNEXPLAINED), page.verdict.map { it.standing })
            assertEquals(2, page.agreeing.size)
            assertTrue(page.breaks.isEmpty())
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
            assertEquals("Agrees until 31 January 2026", line.about)
            val page = pages.only()
            assertEquals(
                listOf(
                    "It agrees with its statements until 31 January 2026.",
                    "Since 28 February 2026 we have 24 GBP less than they say.",
                    "It held 100 GBP before 1 January 2026, the first day that we know of.",
                ),
                page.verdict.map { it.says },
            )
            val broken = page.breaks.single()
            assertEquals(listOf("Paid Cinema", "Paid Cafe"), broken.rows.map { it.description })
            assertEquals(listOf("66", "61"), broken.rows.map { it.after })
            assertEquals("Without Paid Cinema, 24 GBP, it would agree", broken.findings.single().says)
            assertNotNull(broken.from.source)
        }

    @Test
    fun `what an account held before the first day is said and is not a break`() =
        pages(file("bank", listOf(payment("2026-01-10", "Shop", "10"), balance("2026-02-01", "110")))) { pages, _ ->
            val page = pages.only()
            assertTrue(page.breaks.isEmpty())
            assertEquals("It held 120 GBP before 10 January 2026, the first day that we know of.", page.verdict.last().says)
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
    fun `accounts that no statement states a balance for are counted`() =
        pages(AGREEING, file("other", listOf(record("2026-02-02", "Interest", line("Saver", "1", LineStanding.Own), line("Bank", "-1"))))) {
            pages,
            _,
            ->
            assertEquals(listOf("Saver"), pages.unchecked(emptySet()).map { it.title })
            assertEquals(1, pages.balances(emptySet()).unchecked)
        }
}
