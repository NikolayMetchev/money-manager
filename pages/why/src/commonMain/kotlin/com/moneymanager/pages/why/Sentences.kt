package com.moneymanager.pages.why

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.FactReason
import com.moneymanager.core.engine.Join
import com.moneymanager.core.engine.JoinedBy
import com.moneymanager.core.engine.Rests
import com.moneymanager.core.queries.Exchanged
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.core.queries.SourceSummary
import com.moneymanager.core.queries.TransactionDetail
import com.moneymanager.core.queries.exchangeSides
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure
import com.moneymanager.pages.parts.priceSentence
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal const val ISO_DATE_LENGTH = 10

/** "8 May 2026", or what was given if it isn't a date. */
fun day(text: String): String = runCatching { dateText(LocalDate.parse(text.take(ISO_DATE_LENGTH))) }.getOrDefault(text)

/** "8 May 2026, 09:14". */
internal fun moment(
    text: String,
    zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
): String =
    runCatching {
        val at = Instant.parse(text).toLocalDateTime(zone)
        "${dateText(at.date)}, ${at.hour.toString().padStart(2, '0')}:${at.minute.toString().padStart(2, '0')}"
    }.getOrDefault(text)

/** What a source is called: a file's or a connection's name, else what was typed. */
fun SourceSummary.called(): String =
    when {
        name.isNotEmpty() -> name
        kind == SourceKind.TYPED -> "Typed by you"
        else -> "A source that has been erased"
    }

/** Who says it: the institution, else the source. */
internal fun SourceSummary.who(): String = institution ?: called()

/**
 * What a fact rests on. [used] is the source of the record that was used, [others] how many more say the same, and
 * [differing] what the others say instead.
 */
internal fun restsSentence(
    reason: FactReason,
    used: SourceSummary?,
    others: Int,
    differing: String?,
    older: Boolean,
): String {
    val named = used?.who().orEmpty()
    val dated = used?.let { ", ${day(it.producedAt)}" }.orEmpty()
    return when (reason.rests) {
        Rests.AGREED -> {
            when {
                named.isEmpty() -> ""
                others == 0 -> "According to $named"
                else -> "According to $named and $others ${if (others == 1) "other" else "others"}"
            }
        }

        Rests.NEWEST -> {
            "According to $named$dated." + differing?.let { " ${if (older) "An older one" else "Another"} says $it" }.orEmpty()
        }

        Rests.EARLIEST -> {
            "According to $named." + differing?.let { " Another says $it" }.orEmpty()
        }

        Rests.CHOSEN -> {
            "From ${used?.called().orEmpty()}, chosen by you"
        }

        Rests.TYPED -> {
            "Changed by you." + differing?.let { " The source says $it" }.orEmpty()
        }

        Rests.WORKED_OUT -> {
            "Worked out"
        }

        Rests.NOBODY -> {
            "Nobody has said where this went"
        }
    }
}

internal fun joinedSentence(join: Join): String =
    when (join.by) {
        JoinedBy.PERSON -> "You said that these are one payment"
        JoinedBy.IDENTIFIER -> "Both have the ${join.detail.substringBefore(' ')} ${join.detail.substringAfter(' ')}"
        JoinedBy.ANSWER -> "You gave this as what was missing"
        JoinedBy.SAME_LINE -> "Both list this amount on this account, on the same day"
        JoinedBy.EACH_NAMES_THE_OTHER -> "Each says that it was the other"
        JoinedBy.ONE_NAMES_THE_OTHER -> "One names the other, and the other says nothing of where it went"
        JoinedBy.EXCHANGE -> "Two halves of one exchange"
        JoinedBy.AMOUNT_AND_TIME -> "The same amount, ${apart(join)}, and nothing else fits"
        JoinedBy.UNKNOWN -> "The app takes these for one payment"
    }

/** How far apart two dates are, as matching counts them: it says so where it left out weekends or holidays. */
private fun apart(join: Join): String {
    val days = join.detail.toLongOrNull() ?: 0
    val working = join.workingDays.toLong()
    val apart =
        when {
            days == 0L -> "the same day"
            working != days && working == 0L -> "with no working day between"
            working != days -> "${counted(working, "working day")} apart"
            else -> "${counted(days, "day")} apart"
        }
    val holidays = join.holidays.map { dateText(it) }
    return when (holidays.size) {
        0 -> apart
        1 -> "$apart, ${holidays.single()} being a holiday"
        else -> "$apart, ${holidays.dropLast(1).joinToString()} and ${holidays.last()} being holidays"
    }
}

private fun counted(
    count: Long,
    what: String,
): String = if (count == 1L) "one $what" else "$count ${what}s"

/** "Gave 100.00 GBP for 115.00 EUR", and the price where one thing was given for one other. */
internal fun exchangeSentences(detail: TransactionDetail): Pair<String, String> {
    val [gave, got] = detail.exchangeSides()
    if (gave.isEmpty() || got.isEmpty()) return "" to ""

    fun totals(amounts: List<Exchanged>) =
        amounts
            .groupBy { it.leg.leg.asset.symbol }
            .map { [symbol, of] -> symbol to of.fold(BigDecimal.ZERO) { total, one -> total + one.amount } }
    val given = totals(gave)
    val received = totals(got)

    fun said(amounts: List<Pair<String, BigDecimal>>) =
        amounts.joinToString(" and ") { [symbol, amount] -> figure(amount, symbol, signs = Signs.NONE).toString() }
    val price =
        given.singleOrNull()?.let { [gaveAsset, gaveAmount] ->
            received.singleOrNull()?.let { [gotAsset, gotAmount] -> priceSentence(gaveAmount, gaveAsset, gotAmount, gotAsset) }
        }
    return "Gave ${said(given)} for ${said(received)}" to price.orEmpty()
}
