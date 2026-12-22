package com.moneymanager.database.mapper

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.P60Line
import com.moneymanager.domain.model.P60Transfer
import com.moneymanager.domain.model.TransferId
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import kotlin.time.Instant.Companion.fromEpochMilliseconds

object P60TransferMapper {
    @Suppress("LongParameterList")
    fun mapRaw(
        id: Long,
        timestamp: Long,
        description: String,
        amount: String,
        sourceAccountId: Long,
        sourceAccountName: String,
        targetAccountId: Long,
        targetAccountName: String,
        assetId: Long,
        assetCode: String,
        assetName: String,
        assetScaleFactor: Long,
        assetFractionDigits: Long?,
        assetKind: String,
        employment: String,
        line: String,
        taxCode: String,
        niLetter: String,
        niBands: String,
    ): P60Transfer {
        val asset = AssetRowMapper.buildAsset(assetId, assetCode, assetName, assetScaleFactor, assetFractionDigits, assetKind)
        return P60Transfer(
            transferId = TransferId(id),
            timestamp = fromEpochMilliseconds(timestamp),
            description = description,
            sourceAccountId = AccountId(sourceAccountId),
            sourceAccountName = sourceAccountName,
            targetAccountId = AccountId(targetAccountId),
            targetAccountName = targetAccountName,
            amount = Money(BigInteger(amount), asset),
            employment = employment,
            taxYear = taxYearEndingOn(fromEpochMilliseconds(timestamp)),
            line = P60Line.of(line),
            taxCode = taxCode,
            niLetter = niLetter,
            niBands = niBands,
        )
    }
}

private val UK = TimeZoneContext.System.get("Europe/London")

// A P60 is dated the day its tax year ends, 5 April: the year starts the April before.
private fun taxYearEndingOn(timestamp: Instant): Int = timestamp.toLocalDateTime(UK).year - 1
