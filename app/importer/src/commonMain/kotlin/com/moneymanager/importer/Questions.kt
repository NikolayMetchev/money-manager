package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.QuestionKind
import com.moneymanager.importengineapi.QuestionRef
import kotlinx.datetime.LocalDate

// What To do asks isn't stored (reconciliation.md, "Closing and putting off"). Only that a person closed or put off a
// question is, by its kind and by what it is about.

/** The kinds that no other decision answers, so a person can leave them as they are. */
private val CLOSABLE = setOf(QuestionKind.UNREADABLE, QuestionKind.NOT_LISTED)

/** The rows or items of a source that can't be read for one reason. */
fun unreadableQuestion(
    source: SourceKey,
    reason: String,
): QuestionRef = QuestionRef(QuestionKind.UNREADABLE, "${source.value}\n$reason")

suspend fun LedgerDatabase.closedQuestions(): Set<QuestionRef> =
    read.reconciliationQueries
        .closedQuestions()
        .awaitAsList()
        .map { QuestionRef(QuestionKind.valueOf(it.kind), it.subject) }
        .toSet()

/** Leaves a question as it is. It is a decision: it is in the history and can be withdrawn. */
suspend fun LedgerDatabase.closeQuestion(
    question: QuestionRef,
    at: ChangeStamp,
) {
    require(question.kind in CLOSABLE) { "That question is answered, not closed" }
    require(question !in closedQuestions()) { "The question is closed already" }
    decideShown(at, emptyList()) { change ->
        write.decisionsQueries.insertDecision(change)
        val decision = read.ledgerQueries.lastId().awaitAsOne()
        write.reconciliationQueries.closeQuestion(decision, question.kind.name, question.subject)
    }
}

/** Puts a question off until [until], the first day on which it is asked again. A setting, with no history. */
suspend fun LedgerDatabase.putOffQuestion(
    question: QuestionRef,
    until: LocalDate,
    today: LocalDate,
) {
    transaction {
        write.settingsQueries.dropPassedQuestions(today.toString())
        write.settingsQueries.putOffQuestion(question.kind.name, question.subject, until.toString())
        write.ledgerQueries.renewMark()
    }
}

/** "Ask again now". */
suspend fun LedgerDatabase.askQuestionAgain(question: QuestionRef) {
    transaction {
        write.settingsQueries.askQuestionAgain(question.kind.name, question.subject)
        write.ledgerQueries.renewMark()
    }
}

/** The questions that are put off on [today], with the first day on which each is asked again. */
suspend fun LedgerDatabase.putOffQuestions(today: LocalDate): Map<QuestionRef, LocalDate> =
    read.settingsQueries
        .putOffQuestions(today.toString())
        .awaitAsList()
        .associate { QuestionRef(QuestionKind.valueOf(it.kind), it.subject) to LocalDate.parse(it.until_date) }
