package com.moneymanager.test.di
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.MATCHING_RULES
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.finishSetup
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.simulateOlderConclusion
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** Seeds one payment whose conclusion an older version did not produce. */
suspend fun LedgerDatabase.seedRulesReview() {
    finishSetup()
    check(importRulesTestFile("Bank", 1) == RequestStatus.SAVED)
    simulateOlderConclusion(stamp.time, MATCHING_RULES - 1)
}

suspend fun LedgerDatabase.importRulesTestFile(
    name: String,
    day: Int,
): RequestStatus {
    val row = SourceRow(0, 1)
    val asset = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))

    fun line(
        account: String,
        standing: Standing,
        amount: String,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
        asset,
        BigDecimal(amount),
        setOf(row),
        listOf(Place.Cell(0, 1, 0)),
    )

    val batch =
        FileBatch(
            "$name.csv",
            mapOf(row to listOf(name)),
            ImportBatch(
                SourceKey(name),
                producedAt = stamp.time,
                reading = Reading(name),
                records =
                    listOf(
                        ImportRecord(
                            EventTime.DateOnly(LocalDate(2026, 12, day)),
                            "Payment",
                            lines = listOf(line(name, Standing.Own, "-50"), line("Shop", Standing.Claimed, "50")),
                        ),
                    ),
            ),
            name.encodeToByteArray(),
        )
    return applyRequest(ImportRequest(listOf(batch), stamp)).status
}

private val stamp = Instant.parse("2026-12-29T00:00:00Z").onTestDevice()
