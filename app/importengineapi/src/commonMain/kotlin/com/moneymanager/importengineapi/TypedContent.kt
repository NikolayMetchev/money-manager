package com.moneymanager.importengineapi

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.LedgerDecimalSerializer
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.PayPeriod
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.TransactionIdentifier
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Part of a typed amount, as an item on a receipt. */
@Serializable
data class TypedPart(
    val description: String,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
    /** The figures the part counts towards. */
    val figures: List<LineFigure> = emptyList(),
)

/** One amount of a typed record. It is a claim, as a person is no account's statement. */
@Serializable
data class TypedLine(
    val account: AnswerAccount,
    val asset: Long,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
    /** One side of an exchange. */
    val exchanged: Boolean = false,
    /** The line of this record, by its place, that this one is a fee of. */
    val feeOf: Int? = null,
    /** What the amount was made of. */
    val parts: List<TypedPart> = emptyList(),
    /** The figures the amount counts towards. */
    val figures: List<LineFigure> = emptyList(),
)

/** A total that a typed document states for one figure over the days [from] to [through]: a payslip's year so far. */
@Serializable
data class TypedTotal(
    val account: AnswerAccount,
    val asset: Long,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
    val figure: LineFigure,
    val from: LocalDate,
    val through: LocalDate,
)

/** What a person types: a payment, an exchange, a fee or what an amount was made of. */
@Serializable
data class TypedRecord(
    val time: EventTime,
    val description: String,
    val lines: List<TypedLine>,
    val attributes: Map<String, String> = emptyMap(),
    /** It only says what an amount was made of: it never decides an amount, a date or a description. */
    val onlyItemises: Boolean = false,
    /** The totals a document states, which move nothing. A yearly summary, such as a P60, has nothing else. */
    val totals: List<TypedTotal> = emptyList(),
    /** What a file of the same document would call it, so that the two are one. */
    val identifiers: Set<TransactionIdentifier> = emptySet(),
    val payPeriod: PayPeriod? = null,
    /** The record to change, or null to add one. */
    val key: SourceKey? = null,
)

/** Stands, in a decision of the same request, for the record that `typed[index]` of the request saves. */
fun typedRecordId(index: Int): Long = -1L - index
