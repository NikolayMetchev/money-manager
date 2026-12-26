package com.moneymanager.tools.sampledb

import com.moneymanager.core.db.completeSetup
import com.moneymanager.core.db.setLedgerDefaultCurrency
import com.moneymanager.core.db.withFileLedger
import com.moneymanager.core.engine.EntityKind
import com.moneymanager.core.engine.createEntity
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.sampledata.SAMPLE_DEVICE
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import java.io.File
import kotlin.time.Instant
import kotlin.time.measureTime

private const val SEED = 1254
private const val PAYMENTS = "--payments="

/** The day the sample counts back from: fixed, so that a build output doesn't depend on when it was built. */
private val TODAY = Instant.parse("2026-12-20T00:00:00Z")

private const val USAGE = "usage: sample-db [--empty | --payments=<count>] <output.db>"

/**
 * Writes a database of made-up data to the path given, replacing what is there: the example of each feature and `--payments`
 * everyday payments. `--empty` writes one with no people, accounts or transactions, only a default currency and the wizard
 * done, as a floor for start-up times.
 */
fun main(args: Array<String>) {
    val options = args.filter { it.startsWith("--") }
    require(options.all { it == "--empty" || it.startsWith(PAYMENTS) } && options.size <= 1) { USAGE }
    val empty = "--empty" in options
    val size =
        options.singleOrNull { it.startsWith(PAYMENTS) }?.let { SampleSize(it.removePrefix(PAYMENTS).toInt()) } ?: SampleSize.MEDIUM
    val output = File(requireNotNull(args.singleOrNull { !it.startsWith("--") }) { USAGE }).absoluteFile
    for (suffix in listOf("", "-wal", "-shm", "-journal")) File(output.path + suffix).delete()
    val taken =
        measureTime {
            runBlocking {
                withFileLedger(Path(output.path)) { database ->
                    if (empty) {
                        database.setLedgerDefaultCurrency(database.createEntity(EntityKind.ASSET, "GBP", ChangeStamp(TODAY, SAMPLE_DEVICE)))
                        database.completeSetup()
                    } else {
                        generateSampleData(database, size, SEED, TODAY)
                    }
                }
            }
        }
    System.err.println("Wrote ${output.name} in $taken")
}
