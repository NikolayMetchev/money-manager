package com.moneymanager.core.sampledata

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Device
import com.moneymanager.tasks.Progress
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.random.Random
import kotlin.time.Instant

/** The made-up computer that the sample data was added on. */
val SAMPLE_DEVICE = Device("00000000-0000-0000-0000-000000000000", "Sample computer")

/**
 * Fills an empty database with made-up data that shows each feature, plus [size] everyday payments, all dated before [now].
 * The same seed, size and time give the same ledger. It all goes in the way real data does: files through the built-in
 * strategies, an answer from a provider, and requests of the engine, so every figure has something to show for itself.
 */
suspend fun generateSampleData(
    database: MoneyManagerDatabase,
    size: SampleSize,
    seed: Int,
    now: Instant,
    progress: (Progress) -> Unit = {},
) {
    val dates = SampleDates(now.toLocalDateTime(TimeZone.UTC).date)
    val context = SampleContext(database, dates, Random(seed), seed, ChangeStamp(now, SAMPLE_DEVICE))
    val steps =
        listOf<Pair<String, suspend SampleContext.() -> Unit>>(
            "Places and settings" to { addSettings() },
            "Statements" to { addStatements() },
            "Payslips" to { addPayslips() },
            "Downloads" to { addDownload() },
            "Trades, gaps and comparisons" to { addBatches() },
            "People and accounts" to { addPeopleAndAccounts() },
            "Decisions" to { addDecisions() },
            "Locations" to { addAccountLocation() },
            "Categories" to { addCategories() },
            "Folders" to { addFolder() },
            "Everyday payments" to { addEveryday(size) },
            "Finishing" to { finish() },
        )
    steps.forEachIndexed { index, [name, step] ->
        progress(Progress(name, fraction = index.toFloat() / steps.size, processed = index, total = steps.size))
        context.step()
    }
    progress(Progress("Sample data added", fraction = 1f, processed = steps.size, total = steps.size))
}
