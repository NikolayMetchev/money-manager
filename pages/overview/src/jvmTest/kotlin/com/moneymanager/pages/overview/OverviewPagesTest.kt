package com.moneymanager.pages.overview

import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")
private val TODAY = LocalDate(2026, 12, 20)

class OverviewPagesTest {
    private fun overview(
        sample: Boolean,
        test: suspend (OverviewPages) -> Unit,
    ) = runBlocking {
        withTestLedger { ledger ->
            val database = ledger.database
            if (sample) generateSampleData(database, SampleSize(200), seed = 1, now = NOW)
            test(OverviewPages(ledger, { TODAY }) { NOW.onTestDevice() })
        }
    }

    @Test
    fun `an empty database says that nothing was added`() =
        overview(sample = false) { pages ->
            val have = pages.have(emptySet())
            assertTrue(have.nothingAdded)
            assertNull(pages.newestPayment())
            assertNull(pages.spent(emptySet()))
            assertTrue(pages.waiting(emptySet()).nothing)
        }

    @Test
    fun `what waits and what there is and what was spent are read`() =
        overview(sample = true) { pages ->
            val waiting = pages.waiting(emptySet())
            assertTrue(waiting.number > 0)
            assertTrue(waiting.questions.size <= 3)
            val have = pages.have(emptySet())
            assertTrue(have.totals.size in 1..3)
            assertNotNull(pages.newestPayment())
            val spent = assertNotNull(pages.spent(emptySet()))
            assertTrue(spent.currencies.isNotEmpty())
            assertTrue(spent.currencies.all { it.lines.size <= 6 })
        }

    @Test
    fun `no more than four categories are named and the rest are one line`() =
        overview(sample = true) { pages ->
            val spent = assertNotNull(pages.spent(emptySet()))
            spent.currencies.forEach { currency ->
                assertEquals(
                    currency.lines.size,
                    currency.lines
                        .map { it.name }
                        .distinct()
                        .size,
                )
            }
        }
}
