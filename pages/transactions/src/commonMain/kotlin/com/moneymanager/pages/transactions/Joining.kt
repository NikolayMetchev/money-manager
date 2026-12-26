package com.moneymanager.pages.transactions

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.AnswerAccount
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.TypedLine
import com.moneymanager.core.engine.TypedRecord
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.engine.typedRecordId
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.DetailQueries
import com.moneymanager.core.queries.LegLine
import com.moneymanager.core.queries.LikelyMatch
import com.moneymanager.core.queries.LikelyQueries
import com.moneymanager.core.queries.Likeness
import com.moneymanager.core.queries.RecordDetail
import com.moneymanager.core.queries.RecordLineDetail
import com.moneymanager.core.queries.TransactionDetail
import com.moneymanager.core.queries.UNIDENTIFIED_ACCOUNT
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.Preview
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import com.moneymanager.pages.why.called
import com.moneymanager.pages.why.consequences
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.abs

private const val STATED = "STATED"
private const val OWN = "OWN"
private const val ISO_DATE_LENGTH = 10

/** One of the two payments, as its own statement says it. */
data class JoinSide(
    val transaction: Long,
    /** The file or the connection that says it. */
    val source: String,
    val date: String,
    val amount: Figure,
    val account: String,
    /** Who the source says was at the other end. */
    val otherSide: String,
    val description: String,
    /** The other records of the same payment. */
    val more: List<String>,
)

/** A payment that may be the same one. */
data class JoinChoice(
    val side: JoinSide,
    /** Why it is offered, and how it differs. */
    val note: String,
)

/** What a person can say about two amounts that don't agree. */
sealed interface Difference {
    val words: String

    /** The rest was a fee, which the account that paid it paid. */
    data class Fee(
        override val words: String,
    ) : Difference

    /** The amounts of the payment [wrong] are what the other one says. */
    data class Wrong(
        override val words: String,
        val wrong: Long,
    ) : Difference

    /** One currency was changed into another. */
    data class Exchange(
        override val words: String,
    ) : Difference
}

/** Two payments side by side. */
data class JoinComparison(
    val first: JoinSide,
    val second: JoinSide,
    /** Under the second date: "3 days apart", or empty. */
    val datesApart: String,
    val amountsApart: String,
    /** Null when the amounts agree. */
    val question: String?,
    val answers: List<Difference>,
    /** What should be known first, such as that one statement lists both. */
    val remarks: List<String>,
    /** Why they can't be joined. */
    val cannot: String?,
) {
    /** Whether it can be asked for, with [answer] to the [question]. */
    fun ready(answer: Difference?): Boolean = cannot == null && (question == null || answer != null)
}

/**
 * Joining one payment with another (docs/v2/design/ui/transactions.md, "Joining two"). It only reads, and hands the
 * engine one request, whose preview a person always sees first.
 */
class Joining(
    private val database: MoneyManagerDatabase,
    private val stamp: () -> ChangeStamp,
    private val dispatcher: CoroutineDispatcher,
) {
    private val details = DetailQueries(database)
    private val likely = LikelyQueries(database)

    /** A record of a transaction with what it says of its own account. */
    private class Own(
        val detail: TransactionDetail,
        val record: RecordDetail,
        val line: RecordLineDetail,
        val leg: LegLine?,
    ) {
        val amount: BigDecimal get() = leg?.amount ?: line.amount
        val asset: String get() = leg?.asset?.symbol ?: line.asset
        val date: String get() = leg?.date ?: record.date
        val account: String get() = leg?.account?.name ?: line.account
    }

    private suspend fun own(transaction: Long): Own? = details.transaction(transaction)?.let(::own)

    private fun own(detail: TransactionDetail): Own? {
        val legs = detail.legs.associate { it.leg.id to it.leg }
        val owns = detail.records.flatMap { record -> record.lines.filter { it.standing == OWN }.map { record to it } }
        val [record, line] =
            owns.firstOrNull()
                ?: detail.records.firstNotNullOfOrNull { record ->
                    val spoken = record.lines.filter { it.standing != STATED }
                    (spoken.firstOrNull { it.amount < BigDecimal.ZERO } ?: spoken.firstOrNull())?.let { record to it }
                }
                ?: return null
        return Own(detail, record, line, line.leg?.let(legs::get))
    }

    private fun side(own: Own): JoinSide {
        val others =
            own.record.lines
                .filter { it.id != own.line.id && it.standing != STATED }
                .map { it.account }
                .filter { it.isNotBlank() && it != UNIDENTIFIED_ACCOUNT }
                .distinct()
        return JoinSide(
            own.detail.id,
            own.record.source.called(),
            day(own.date),
            figure(own.amount, own.asset),
            own.account,
            others.joinToString(", ").ifEmpty { "nothing said" },
            own.record.description.ifBlank { own.detail.description },
            own.detail.records
                .filter { it.id != own.record.id }
                .map { "${it.source.called()}, ${day(it.date)}: ${it.description}" },
        )
    }

    /** The payments that [transaction] may be joined with, the likeliest first. */
    suspend fun choices(transaction: Long): List<JoinChoice> =
        withContext(dispatcher) {
            val mine = own(transaction) ?: return@withContext emptyList()
            val accounts = mine.detail.ownAccounts()
            likely.matches(transaction).mapNotNull { match ->
                val other = own(match.transaction) ?: return@mapNotNull null
                JoinChoice(side(other), note(mine, other, match, accounts))
            }
        }

    /** The accounts whose own statements say a payment. */
    private fun TransactionDetail.ownAccounts(): Set<String> {
        val names = legs.associate { it.leg.id to it.leg.account.name }
        return records
            .flatMap { record -> record.lines.filter { it.standing == OWN } }
            .mapNotNull { line -> line.leg?.let(names::get) }
            .toSet()
    }

    private fun note(
        mine: Own,
        other: Own,
        match: LikelyMatch,
        accounts: Set<String>,
    ): String {
        val apartInTime =
            when {
                match.days == 0 -> "Same day"
                else -> "${days(match.days)} ${if (match.days < 0) "earlier" else "later"}"
            }
        val apart = other.amount.abs() - mine.amount.abs()
        val amount =
            when {
                mine.asset != other.asset -> null
                apart.compareTo(BigDecimal.ZERO) == 0 -> "same amount"
                else -> "${number(apart)} ${if (apart < BigDecimal.ZERO) "less" else "more"}"
            }
        val suggested = "looks like the same payment".takeIf { match.likeness == Likeness.SUGGESTED }
        val joined =
            (other.detail.ownAccounts() - accounts - other.account)
                .firstOrNull()
                ?.let { "already joined with $it" }
        return listOfNotNull(apartInTime, amount, suggested, joined).joinToString(", ")
    }

    private fun days(days: Int): String = "${abs(days)} ${if (abs(days) == 1) "day" else "days"}"

    private fun number(value: BigDecimal): String = figure(value.abs(), "", signs = Signs.NONE).number

    /** Null if either payment is gone. */
    suspend fun compare(
        first: Long,
        second: Long,
    ): JoinComparison? =
        withContext(dispatcher) {
            val a = own(first) ?: return@withContext null
            val b = own(second) ?: return@withContext null
            val between = LocalDate.parse(a.date.take(ISO_DATE_LENGTH)).daysUntil(LocalDate.parse(b.date.take(ISO_DATE_LENGTH)))
            val sameAsset = a.asset == b.asset
            val apart = a.amount.abs() - b.amount.abs()
            val agree = sameAsset && apart.compareTo(BigDecimal.ZERO) == 0
            val opposite = (a.amount < BigDecimal.ZERO) != (b.amount < BigDecimal.ZERO)
            val out = if (a.amount < BigDecimal.ZERO) a else b
            val into = if (out === a) b else a
            val question =
                when {
                    agree -> null
                    sameAsset -> "The amounts have to agree. What happened to the ${number(apart)}?"
                    opposite -> "Was ${number(out.amount)} ${out.asset} changed into ${number(into.amount)} ${into.asset}?"
                    else -> null
                }
            val answers =
                when {
                    agree -> {
                        emptyList()
                    }

                    sameAsset -> {
                        val fee =
                            Difference.Fee("It was a fee, paid by ${out.account}").takeIf {
                                opposite && out.amount.abs() > into.amount.abs() && out.leg?.account?.key is AccountKey.Linked
                            }
                        listOfNotNull(fee) + wrong(a, b) + wrong(b, a)
                    }

                    opposite -> {
                        listOf(Difference.Exchange("Yes, it was an exchange"))
                    }

                    else -> {
                        emptyList()
                    }
                }
            val cannot = cannot(a, b, sameAsset || opposite)
            JoinComparison(
                side(a),
                side(b),
                if (between == 0) "" else "${days(between)} apart",
                if (agree || !sameAsset) "" else "${number(apart)} apart",
                question.takeIf { cannot == null },
                answers.takeIf { cannot == null }.orEmpty(),
                remarks(a, b),
                cannot,
            )
        }

    private fun cannot(
        a: Own,
        b: Own,
        comparable: Boolean,
    ): String? =
        when {
            a.detail.voidReason != null || b.detail.voidReason != null -> "A payment that didn't happen can't be joined"
            !comparable -> "Two currencies can only be one payment if one was changed into the other"
            else -> null
        }

    private fun wrong(
        wrong: Own,
        right: Own,
    ) = Difference.Wrong(
        "${wrong.record.source.called()} is wrong: it was ${number(right.amount)}",
        wrong.detail.id,
    )

    private suspend fun remarks(
        a: Own,
        b: Own,
    ): List<String> {
        val both =
            a.detail.records.map { it.source } intersect
                b.detail.records
                    .map { it.source }
                    .toSet()
        val told =
            likely.toldApart(a.detail.records.map { it.id }, b.detail.records.map { it.id }).isNotEmpty()
        return listOfNotNull(
            both.firstOrNull()?.let { "${it.called()} lists two payments. They can still be one." },
            "You said before that they aren't one payment. That is taken back.".takeIf { told },
        )
    }

    /** What joining [first] with [second] would do, to agree to. */
    suspend fun ask(
        first: Long,
        second: Long,
        answer: Difference?,
    ): Outcome =
        withContext(dispatcher) {
            val comparison = compare(first, second) ?: return@withContext Outcome.Refused("This payment is gone")
            if (!comparison.ready(answer)) return@withContext Outcome.Refused(comparison.cannot ?: "Say what the difference was")
            val a = requireNotNull(own(first))
            val b = requireNotNull(own(second))
            val preview = database.previewRequest(request(a, b, answer))
            val report = preview.report
            if (report.status != RequestStatus.READY) {
                return@withContext Outcome.Refused(report.problems.joinToString(" ").ifEmpty { "It could not be done" })
            }
            val lines = listOf("These will be one payment.") + comparison.remarks + consequences(report)
            Outcome.Ask(
                Preview("They are one", lines) {
                    withContext(dispatcher) {
                        val saved = preview.confirm()
                        if (saved.status == RequestStatus.SAVED) {
                            null
                        } else {
                            saved.problems.firstOrNull() ?: "Something was saved meanwhile. Try again"
                        }
                    }
                },
            )
        }

    /** A record of [transaction], by which it is found again after a save. */
    suspend fun recordOf(transaction: Long): Long? = withContext(dispatcher) { own(transaction)?.record?.id }

    /** Where [record] ended up. */
    suspend fun transactionOf(record: Long): Long? =
        withContext(dispatcher) { database.ledgerQueries.recordTransaction(record).awaitAsOneOrNull() }

    private suspend fun request(
        a: Own,
        b: Own,
        answer: Difference?,
    ): ImportRequest {
        val apart = likely.toldApart(a.detail.records.map { it.id }, b.detail.records.map { it.id })
        val decisions =
            (apart.map { RequestDecision.Withdraw(it) } + RequestDecision.SameEvent(a.record.id, b.record.id, true))
                .toMutableList()
        val typed = mutableListOf<TypedRecord>()
        when (answer) {
            null -> {}

            is Difference.Exchange -> {
                decisions += RequestDecision.Exchanged(a.line.id)
                decisions += RequestDecision.Exchanged(b.line.id)
            }

            is Difference.Fee -> {
                val out = if (a.amount < BigDecimal.ZERO) a else b
                val into = if (out === a) b else a
                typed += fee(out, out.amount.abs() - into.amount.abs())
                decisions += RequestDecision.SameEvent(typedRecordId(0), out.record.id, true)
            }

            is Difference.Wrong -> {
                val wrong = if (answer.wrong == a.detail.id) a else b
                val right = if (wrong === a) b else a
                decisions += RequestDecision.CorrectAmounts(corrections(wrong, right.amount.abs()))
            }
        }
        return ImportRequest(time = stamp(), typed = typed, decisions = decisions)
    }

    private fun fee(
        out: Own,
        difference: BigDecimal,
    ): TypedRecord {
        val leg = requireNotNull(out.leg) { "Nothing says which account paid" }
        val account = (leg.account.key as AccountKey.Linked).id
        val asset = requireNotNull((leg.asset.key as? AssetKey.Linked)?.id) { "The fee is in an asset that isn't known" }
        return TypedRecord(
            EventTime.DateOnly(LocalDate.parse(out.date.take(ISO_DATE_LENGTH))),
            "",
            listOf(
                TypedLine(AnswerAccount.Known(account), asset, -difference),
                TypedLine(AnswerAccount.Fees(account), asset, difference, feeOf = 0),
            ),
        )
    }

    /** Every amount of [wrong]'s asset, on every record of it, becomes [size], each the way it went. */
    private fun corrections(
        wrong: Own,
        size: BigDecimal,
    ): Map<Long, BigDecimal> {
        val assets = wrong.detail.legs.associate { it.leg.id to it.leg.asset.symbol }
        return wrong.detail.records
            .flatMap { it.lines }
            .filter { it.standing != STATED && it.leg?.let(assets::get) == wrong.asset && it.amount.abs().compareTo(size) != 0 }
            .associate { it.id to if (it.amount < BigDecimal.ZERO) -size else size }
    }
}
