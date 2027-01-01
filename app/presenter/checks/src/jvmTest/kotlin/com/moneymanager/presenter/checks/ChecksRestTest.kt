package com.moneymanager.presenter.checks

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.IntegrityProblem
import com.moneymanager.database.ProblemAbout
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.CoverageRef
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.why.SourcePlaceRef
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A balance that nothing of ours explains, with days after its file that nothing covers. */
private val SHORT =
    file(
        "bank",
        listOf(
            balance("2026-01-01", "100"),
            payment("2026-01-31", "Shop", "10"),
            balance("2026-01-31", "90"),
            balance("2026-02-28", "150"),
        ),
    )

private val BANK = file("bank", listOf(payment("2026-03-01", "Shop", "40"), payment("2026-03-04", "Garden", "7")))

private val OTHER =
    koinly(
        payment("2026-03-05", "Cafe", "8"),
        payment("2026-03-06", "Library", "9"),
    )

class ChecksRestTest {
    @Test
    fun `startup findings give way to the full check`() =
        runTest {
            val logical = IntegrityProblem("Logical problem", ProblemAbout.LINE, 1)
            val foreignKey = IntegrityProblem("Foreign key problem", ProblemAbout.OTHER)
            val counts = mutableListOf<Int>()
            val check =
                OwnCheck(
                    ran = { counts.add(it) },
                    startupCheck = { listOf(logical) },
                ) { listOf(logical, foreignKey) }

            check.runAtStartup()
            assertEquals(listOf(logical.kind), assertNotNull(check.found.value).problems.map { it.kind })
            check.run()
            check.runAtStartup()
            assertEquals(listOf(logical.kind, foreignKey.kind), assertNotNull(check.found.value).problems.map { it.kind })
            assertEquals(listOf(1, 2), counts)
        }

    private suspend fun ChecksPages.balancePage(): BalancePage {
        val line =
            balances(emptySet())
                .part.lines
                .single()
        return assertNotNull(balance(line.ref as BalanceCheckRef))
    }

    @Test
    fun `a break offers a payment of the difference in the right direction`() =
        pages(SHORT) { pages, _ ->
            val form =
                assertNotNull(
                    pages
                        .balancePage()
                        .breaks
                        .single()
                        .add,
                )

            // They have 60 more than we do, so it came in to the account.
            assertEquals("Current", (form.to as FormAccount.Known).name)
            assertNull(form.from)
            assertEquals("60", form.amount)
            assertEquals("2026-02-28", form.date)
        }

    @Test
    fun `days of a break that no file covers are said and lead to what is covered`() =
        pages(
            SHORT,
            file("later", listOf(payment("2026-04-15", "Kiosk", "1"), balance("2026-04-30", "88"))),
        ) { pages, _ ->
            val findings =
                pages
                    .balancePage()
                    .breaks
                    .first()
                    .findings

            assertEquals("Nothing covers 1 March to 14 April 2026", findings.single { it.ref == CoverageRef }.says)
        }

    @Test
    fun `a misread balance is corrected and the break goes`() =
        pages(SHORT) { pages, _ ->
            val broken = pages.balancePage().breaks.single()
            assertEquals("150", broken.to.typed)

            val line = assertNotNull(broken.to.line)
            val refused = assertIs<SaveOutcome.Refused>(pages.correctBalance(line, "unknown"))
            assertEquals("This isn't an amount", refused.reason)
            assertEquals(SaveOutcome.Saved(), pages.correctBalance(line, "90"))

            assertTrue(pages.balancePage().breaks.isEmpty())
        }

    @Test
    fun `counting many says what can't be counted and asks once for each account`() =
        pages(BANK, OTHER) { pages, _ ->
            val records = pages.records()

            val plan = pages.countPlan(KOINLY, emptySet(), records)

            assertEquals(records.toSet(), plan.countable.toSet())
            assertTrue(plan.cannot.isEmpty())
            assertEquals(listOf("Cafe", "Library"), plan.unlinked.map { it.theirs })
        }

    @Test
    fun `a filter narrows the rows and the numbers follow`() =
        pages(BANK, OTHER) { pages, _ ->
            val filter = ComparisonFilter(atLeast = BigDecimal("9"))

            val page = assertNotNull(pages.comparison(KOINLY, emptySet(), filter))

            assertEquals("1 only they have, 0 only we have.", page.says)
            assertEquals(
                listOf("Paid Library"),
                pages.rows(KOINLY, emptySet(), BucketKey(ComparisonBucket.ONLY_THEIRS), 10, filter).map { it.title },
            )
        }

    @Test
    fun `ours outside the days that the comparison covers is still near an event`() =
        pages(BANK, koinly(payment("2026-03-03", "Cafe", "8"))) { pages, _ ->
            val event = assertNotNull(pages.event(KOINLY, pages.records().single(), emptySet()))

            assertEquals(listOf("Paid Shop", "Paid Garden"), event.near.map { it.description })
            assertTrue(event.lines.all { it.ref is SourcePlaceRef })
        }

    @Test
    fun `a payment out that falls short is offered its fee`() =
        pages(BANK, koinly(payment("2026-03-01", "Elsewhere", "41"))) { pages, _ ->
            val event = assertNotNull(pages.event(KOINLY, pages.records().single(), emptySet()))
            val ours = event.near.filter { it.account == "Current" && it.value == "-40" }

            val form = assertNotNull(missingFee(event, ours))

            assertEquals(listOf("1"), form.fees.map { it.amount })
            assertEquals(
                "Current",
                form.fees
                    .single()
                    .account
                    ?.name,
            )
            assertEquals("2026-03-01", form.date)
            assertNull(missingFee(event, emptyList()))
        }

    @Test
    fun `what the own check finds is said by kind and reported without names`() =
        runTest {
            val check =
                OwnCheck {
                    listOf(
                        IntegrityProblem("A transaction does not balance", ProblemAbout.TRANSACTION, 3),
                        IntegrityProblem("A transaction has an invalid amount", ProblemAbout.TRANSACTION, 4),
                    )
                }
            assertNull(check.found.value)

            check.run()

            val found = assertNotNull(check.found.value)
            assertEquals(listOf("2 transactions don't add up."), found.says)
            assertEquals(listOf(TransactionRef(3), TransactionRef(4)), found.problems.map { it.ref })
            assertTrue("A transaction does not balance: 3" in found.report)
        }

    private suspend fun ChecksPages.records(): List<Long> =
        rows(KOINLY, emptySet(), BucketKey(ComparisonBucket.ONLY_THEIRS), 10).map { (it.ref as ComparedEventRef).record }
}
