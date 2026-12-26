package com.moneymanager.pages.todo

import com.moneymanager.core.engine.SameAccountReason
import com.moneymanager.core.engine.SuggestionKind
import com.moneymanager.core.queries.Question
import com.moneymanager.core.queries.QuestionLine
import com.moneymanager.core.queries.QuestionRecord
import com.moneymanager.core.queries.QuestionSubject
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure
import kotlinx.datetime.LocalDate

/** How many decimal places each asset is written with. */
internal typealias Decimals = Map<Long, Int>

internal fun day(date: String): String = if (date.isEmpty()) "" else dateText(LocalDate.parse(date))

internal fun QuestionLine.figure(
    decimals: Decimals,
    signs: Signs = Signs.CHANGE,
): Figure = figure(amount, symbol ?: code, decimals[asset] ?: 0, signs)

internal val QuestionLine.accountWords: String get() = accountName ?: written

/** The amounts of a record: its own, else all that it says. */
internal fun QuestionRecord.amounts(decimals: Decimals): List<Figure> =
    lines.filter { it.own }.ifEmpty { lines }.map { it.figure(decimals) }

internal fun counted(
    count: Int,
    thing: String,
): String = if (count == 1) "1 $thing" else "$count ${thing}s"

/** The question in a sentence, as short as a line of the list. */
internal fun title(
    question: Question,
    records: Map<Long, QuestionRecord>,
    decimals: Decimals,
): String {
    val first = question.records.firstNotNullOfOrNull(records::get)
    val amount =
        first
            ?.amounts(decimals)
            ?.firstOrNull()
            ?.let { it.number.trimStart('+', '−') + " " + it.asset }
            .orEmpty()
    return when (val subject = question.subject) {
        is QuestionSubject.Gap -> {
            "What was the ${subject.name.lowercase()}?"
        }

        is QuestionSubject.SetAside -> {
            if (subject.reason == UNRESOLVED_ASSET) "Which asset is it?" else "The sources don't agree"
        }

        is QuestionSubject.Matches -> {
            matchTitle(subject.suggestions.first().kind, amount)
        }

        is QuestionSubject.SameAccount -> {
            "Are ${subject.first} and ${subject.second} one account?"
        }

        is QuestionSubject.Unreadable -> {
            "${counted(subject.places.size, "row")} of ${subject.source} can't be read"
        }

        is QuestionSubject.Lost -> {
            val was = subject.content.record
            "Which payment was meant to be changed, of ${day(was.date)}?"
        }

        is QuestionSubject.Whose -> {
            subject.card?.let { "Whose card ends in $it?" } ?: "Which account is ${subject.name}?"
        }
    }
}

/** What tells a line of the list from another with the same title. */
internal fun about(
    question: Question,
    records: Map<Long, QuestionRecord>,
): String {
    val first = question.records.firstNotNullOfOrNull(records::get)
    val where = first?.lines?.firstOrNull { it.own }?.accountWords ?: first?.sourceName.orEmpty()
    val many = if (question.settles > 1) counted(question.settles, "payment") else day(question.date)
    return when (val subject = question.subject) {
        is QuestionSubject.Gap -> "${subject.account}, ${counted(subject.gaps.size, "payment")}"
        is QuestionSubject.SameAccount -> accountReason(subject.suggestion.reason)
        is QuestionSubject.Unreadable -> subject.reason
        is QuestionSubject.Lost -> subject.content.record.description
        is QuestionSubject.Whose -> counted(question.settles, "payment")
        else -> listOf(where, many).filter { it.isNotEmpty() }.joinToString(", ")
    }
}

internal fun accountReason(reason: SameAccountReason): String =
    when (reason) {
        SameAccountReason.KEEP_MATCHING -> "The same payments keep matching between them"
        SameAccountReason.NEARLY_SAME_NAME -> "Their names are nearly the same"
    }

private fun matchTitle(
    kind: SuggestionKind,
    amount: String,
): String =
    when (kind) {
        SuggestionKind.ONE_EVENT -> "Which one received $amount?"
        SuggestionKind.ONE_EVENT_WITH_FEE, SuggestionKind.TWO_CURRENCIES -> "Is $amount one payment?"
        SuggestionKind.EXCHANGE_HALVES -> "What was $amount exchanged for?"
        SuggestionKind.LINES_ADD_UP -> "Which of these make up $amount?"
    }

/** The reason the engine gives for an event of an asset that it can't tell. */
internal const val UNRESOLVED_ASSET = "Unresolved asset"
