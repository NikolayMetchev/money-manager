package com.moneymanager.presenter.spending

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.CategoryChoice
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.onTestDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")
private val TODAY = LocalDate(2026, 12, 20)

class SpendingPagesTest {
    private fun sample(test: suspend (LedgerDatabase, SpendingPages) -> Unit) =
        runBlocking {
            withInMemoryLedger { database ->
                generateSampleData(database, SampleSize(200), seed = 1, now = NOW)
                var later = 0L
                val saving = CoroutineScope(Dispatchers.Default)
                val pages =
                    SpendingPages(database, { TODAY }, {
                        Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                    }, SaveQueues(saving, TaskManager(saving)), Dispatchers.Unconfined)
                try {
                    test(database, pages)
                } finally {
                    saving.cancel()
                }
            }
        }

    @Test
    fun `it starts with the month of the latest payment and adds up to what is left over`() =
        sample { _, pages ->
            val period = pages.start()
            val overview = pages.overview(period, null, emptySet())
            assertNotNull(overview.cameIn)
            assertNotNull(overview.wentOut)
            assertNotNull(overview.chart)
            assertEquals(COLUMNS, overview.chart.columns.size)
            assertEquals(
                period.title,
                overview.chart.columns
                    .last()
                    .name,
            )
            assertTrue(overview.went.isNotEmpty())
        }

    @Test
    fun `payments given a category by who was paid leave the list and undo brings them back`() =
        sample { _, pages ->
            val before = pages.uncategorised(null, emptySet()).model(wentOut = true, GroupOrder.MOST)
            val group = before.groups.first { !it.unidentified }
            pages.give(group.name, listOf(Assignment(group.payments.map { it.record }, CategoryChoice.Named("Errands"))))
            withTimeout(30.seconds) { pages.saves.state.first { !it.busy && it.saved != null } }
            val after = pages.uncategorised(null, emptySet()).model(wentOut = true, GroupOrder.MOST)
            assertEquals(before.count - group.count, after.count)
            assertTrue(pages.categories().any { it.name == "Errands" })
            pages.saves.undo()
            withTimeout(30.seconds) { pages.saves.state.first { !it.busy && it.saved != null } }
            assertEquals(before.count, pages.uncategorised(null, emptySet()).model(true, GroupOrder.NAME).count)
        }

    @Test
    fun `a category says what it came to and who was paid`() =
        sample { _, pages ->
            val food = pages.categories().single { it.name == "Food" }
            val start = pages.start()
            val period =
                generateSequence(start) { it.previous() }.take(24).first { period ->
                    pages.overview(period, null, emptySet()).went.any { row -> row.name == "Spending" }
                }
            val model = assertNotNull(pages.category(food.id, period, null, emptySet()))
            assertEquals("Food", model.name)
            assertNotNull(model.amount)
            assertEquals(model.payments, model.paid.sumOf { it.about.substringBefore(' ').toInt() })
        }

    @Test
    fun `a period that is not over is compared with the same days of the one before`() {
        val comparison = comparisonOf(Period.month(TODAY), TODAY)
        assertEquals("1 to 20 November", comparison.words)
        assertEquals("December so far, 1 to 20 December", comparison.soFar)
        assertEquals("October", comparisonOf(Period.month(LocalDate(2026, 11, 3)), TODAY).words)
        assertEquals("2024", comparisonOf(Period.year(2025), TODAY).words)
    }

    @Test
    fun `choosing a category that was removed reports the refusal`() =
        sample { _, pages ->
            val before = pages.uncategorised(null, emptySet()).model(wentOut = true, GroupOrder.MOST)
            val group = before.groups.first { !it.unidentified }
            pages.give(group.name, listOf(Assignment(group.payments.map { it.record }, CategoryChoice.Existing(Long.MAX_VALUE))))
            val state = withTimeout(30.seconds) { pages.saves.state.first { !it.busy && it.refused.isNotEmpty() } }
            assertTrue(state.refused.getValue(group.name).isNotBlank())
        }
}
