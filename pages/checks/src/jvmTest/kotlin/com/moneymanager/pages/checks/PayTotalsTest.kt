package com.moneymanager.pages.checks

import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.pay.PayYearRef
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class PayTotalsTest {
    @Test
    fun `the payslips and P60 of a tax year are one line that opens that year in Pay`() =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                val now = Instant.parse("2026-12-20T00:00:00Z")
                generateSampleData(database, SampleSize(0), seed = 1, now = now)
                val pages = ChecksPages(ledger) { now.onTestDevice() }
                val line = pages.totals().lines.single()
                assertEquals(PayYearRef("Example Widgets Limited #1234", LocalDate(2025, 4, 6)), line.ref)
            }
        }
}
