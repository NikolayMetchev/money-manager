package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import kotlinx.datetime.LocalDate

// What To do asks isn't stored (reconciliation.md, "Closing and putting off"). Only that a person closed or put off a
// question is, by its kind and by what it is about.

enum class QuestionKind {
    WHOSE_ACCOUNT,
    WHICH_ASSET,
    GAP,
    SAME_EVENT,
    SAME_ACCOUNT,
    SET_ASIDE,
    UNREADABLE,
    NOT_LISTED,
    LOST_DECISION,
    PAY,
    SOURCE,
}

/** The kinds that no other decision answers, so a person can leave them as they are. */
private val CLOSABLE = setOf(QuestionKind.UNREADABLE, QuestionKind.NOT_LISTED)

/** A question by what it is asked about, in words that stay when a source is read again. It has no ids. */
data class QuestionRef(
    val kind: QuestionKind,
    val subject: String,
)

/** The rows or items of a source that can't be read for one reason. */
fun unreadableQuestion(
    source: SourceKey,
    reason: String,
): QuestionRef = QuestionRef(QuestionKind.UNREADABLE, "${source.value}\n$reason")

suspend fun MoneyManagerDatabase.closedQuestions(): Set<QuestionRef> =
    reconciliationQueries
        .closedQuestions()
        .awaitAsList()
        .map { QuestionRef(QuestionKind.valueOf(it.kind), it.subject) }
        .toSet()

/** Leaves a question as it is. It is a decision: it is in the history and can be withdrawn. */
suspend fun MoneyManagerDatabase.closeQuestion(
    question: QuestionRef,
    at: ChangeStamp,
) {
    require(question.kind in CLOSABLE) { "That question is answered, not closed" }
    require(question !in closedQuestions()) { "The question is closed already" }
    decideShown(at, emptyList()) { change ->
        decisionsQueries.insertDecision(change)
        val decision = ledgerQueries.lastId().awaitAsOne()
        reconciliationQueries.closeQuestion(decision, question.kind.name, question.subject)
    }
}

/** Puts a question off until [until], the first day on which it is asked again. A setting, with no history. */
suspend fun MoneyManagerDatabase.putOffQuestion(
    question: QuestionRef,
    until: LocalDate,
    today: LocalDate,
) {
    transaction {
        settingsQueries.dropPassedQuestions(today.toString())
        settingsQueries.putOffQuestion(question.kind.name, question.subject, until.toString())
        ledgerQueries.renewMark()
    }
}

/** "Ask again now". */
suspend fun MoneyManagerDatabase.askQuestionAgain(question: QuestionRef) {
    transaction {
        settingsQueries.askQuestionAgain(question.kind.name, question.subject)
        ledgerQueries.renewMark()
    }
}

/** The questions that are put off on [today], with the first day on which each is asked again. */
suspend fun MoneyManagerDatabase.putOffQuestions(today: LocalDate): Map<QuestionRef, LocalDate> =
    settingsQueries
        .putOffQuestions(today.toString())
        .awaitAsList()
        .associate { QuestionRef(QuestionKind.valueOf(it.kind), it.subject) to LocalDate.parse(it.until_date) }
