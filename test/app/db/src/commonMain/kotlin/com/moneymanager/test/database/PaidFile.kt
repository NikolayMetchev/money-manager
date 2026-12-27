package com.moneymanager.test.database

import com.moneymanager.bigdecimal.BigDecimal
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
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** When every [PaidFile] was made. */
val PAID_TIME = Instant.parse("2026-12-20T00:00:00Z").onTestDevice()

private val PAID_DATE = LocalDate(2026, 12, 1)

/** A statement of [account] with one payment, which names [other] if it says who was at the other end. */
class PaidFile(
    private val account: String,
    private val amount: String,
    private val description: String,
    private val other: String? = null,
    private val date: LocalDate = PAID_DATE,
    private val code: String = "GBP",
    private val source: String = account,
) {
    fun batch(): FileBatch {
        val row = SourceRow(0, 1)
        val asset = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(code))))

        fun line(
            standing: Standing,
            name: String?,
            value: BigDecimal,
        ) = ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOfNotNull(name?.let { Fact(it) }), emptyList())),
            asset,
            value,
            setOf(row),
            listOf(Place.Cell(0, 1, 0)),
        )
        val value = BigDecimal(amount)
        val lines = listOf(line(Standing.Own, account, value), line(Standing.Claimed, other, -value))
        val record = ImportRecord(EventTime.DateOnly(date), description, lines = lines)
        return FileBatch(
            "$source.csv",
            mapOf(row to listOf(amount)),
            ImportBatch(SourceKey(source), producedAt = PAID_TIME.time, reading = Reading(account), records = listOf(record)),
            "$source $amount".encodeToByteArray(),
        )
    }
}
