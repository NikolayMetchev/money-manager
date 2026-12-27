package com.moneymanager.presenter.todo

import com.moneymanager.importengineapi.SameAccountReason
import com.moneymanager.observationmatcher.SuggestionKind
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.figure
import com.moneymanager.query.Question
import com.moneymanager.query.QuestionLine
import com.moneymanager.query.QuestionRecord
import com.moneymanager.query.QuestionSubject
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
            "The sources don't agree"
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

        is QuestionSubject.WhichAsset -> {
            "Which ${subject.code} is it?"
        }

        is QuestionSubject.NotListedPayment -> {
            "${subject.account} doesn't list what you typed, $amount"
        }

        is QuestionSubject.NotAdded -> {
            "${counted(subject.files.size, "file")} not added"
        }

        is QuestionSubject.Pay -> {
            "${jobTitle(subject.job)}: pay isn't complete"
        }

        is QuestionSubject.Pairs -> {
            "Are these ${subject.suggestions.size} payments from ${subject.from} what ${subject.to} received?"
        }

        is QuestionSubject.ConnectionFailed -> {
            "${subject.connection} couldn't be downloaded"
        }

        is QuestionSubject.FileAccount -> {
            "Which account is ${subject.name} for?"
        }

        is QuestionSubject.FolderAccount -> {
            val one = subject.paths.singleOrNull()?.substringAfterLast('/')
            if (one != null) "Which account is $one for?" else "Which account are ${subject.paths.size} files for?"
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
        is QuestionSubject.Gap -> {
            "${subject.account}, ${counted(subject.gaps.size, "payment")}"
        }

        is QuestionSubject.SameAccount -> {
            accountReason(subject.suggestion.reason)
        }

        is QuestionSubject.Unreadable -> {
            subject.reason
        }

        is QuestionSubject.Lost -> {
            subject.content.record.description
        }

        is QuestionSubject.Whose -> {
            counted(question.settles, "payment")
        }

        is QuestionSubject.WhichAsset -> {
            counted(question.settles, "payment")
        }

        is QuestionSubject.NotListedPayment -> {
            listOf(first?.description.orEmpty(), day(question.date))
                .filter { it.isNotEmpty() }
                .joinToString(", ")
        }

        is QuestionSubject.NotAdded -> {
            subject.reason
        }

        is QuestionSubject.Pairs -> {
            counted(subject.suggestions.size, "payment")
        }

        is QuestionSubject.ConnectionFailed -> {
            subject.reason
        }

        is QuestionSubject.FileAccount -> {
            "Added by hand"
        }

        is QuestionSubject.FolderAccount -> {
            listOf(subject.folderName, subject.directory).filter { it.isNotEmpty() }.joinToString("/")
        }

        is QuestionSubject.Pay -> {
            listOfNotNull(
                subject.missing.size
                    .takeIf { it > 0 }
                    ?.let { "${counted(it, "payslip")} missing" },
                subject.unexplained.size
                    .takeIf { it > 0 }
                    ?.let { "${counted(it, "payment")} with no payslip" },
            ).joinToString(", ")
        }

        else -> {
            listOf(where, many).filter { it.isNotEmpty() }.joinToString(", ")
        }
    }
}

/** "Acme Ltd #7" as it is said. */
internal fun jobTitle(subject: String): String = subject.substringBeforeLast(" #") + ", employee " + subject.substringAfterLast(" #", "")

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
