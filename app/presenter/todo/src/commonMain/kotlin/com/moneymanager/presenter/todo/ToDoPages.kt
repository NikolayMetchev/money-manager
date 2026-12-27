package com.moneymanager.presenter.todo

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importdirectory.Change
import com.moneymanager.importdirectory.applyUnlessMoreOnCopy
import com.moneymanager.importdirectory.previewOnCopy
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.QuestionKind
import com.moneymanager.importengineapi.QuestionRef
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.importengineapi.typedRecordId
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.askQuestionAgain
import com.moneymanager.importer.putOffQuestion
import com.moneymanager.importer.suggestedAnswers
import com.moneymanager.importer.undoRequest
import com.moneymanager.presenter.parts.Outcome
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.transactions.Joining
import com.moneymanager.presenter.why.consequences
import com.moneymanager.query.HistoryQueries
import com.moneymanager.query.Question
import com.moneymanager.query.QuestionRecord
import com.moneymanager.query.QuestionSubject
import com.moneymanager.query.ToDoQueries
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** How many questions of a part the list shows at first. */
private const val SHOWN = 50

/** How many payments of a question are shown. */
private const val PAYMENTS_SHOWN = 3

/** How long a question can be put off for. */
enum class PutOff(
    val label: String,
    internal val period: DatePeriod,
) {
    WEEK("In a week", DatePeriod(days = 7)),
    MONTH("In a month", DatePeriod(months = 1)),
}

/**
 * The pages of To do. They read through `app/query`, and hand the engine one request for each answer. Which questions
 * a person put off is a setting.
 */
class ToDoPages(
    private val ledger: Ledger,
    private val today: () -> LocalDate,
    private val stamp: () -> ChangeStamp,
) {
    private val database = ledger.database
    private val queries = ToDoQueries(database)

    private val joining = Joining(ledger, stamp, ioDispatcher)

    /**
     * The questions about [account], or all of them, for the things of [people]. Of each part the first 50, and as many
     * more as [more] asks of it.
     */
    suspend fun list(
        people: Set<Long>,
        account: Long? = null,
        more: Map<ToDoPart, Int> = emptyMap(),
    ): ToDoList {
        val all = queries.questions(today(), pay = true).filter { account == null || account in it.accounts }
        val shown = shownTo(all, people)
        val [putOff, open] = shown.partition { it.putOffUntil != null }
        val groups =
            ToDoPart.entries.mapNotNull { part ->
                val of = open.filter { it.part == part }.sortedWith(ORDER).accountsFirst()
                if (of.isEmpty()) null else ToDoGroup(part, lines(of.take(SHOWN + (more[part] ?: 0))), of.size)
            }
        return ToDoList(
            open.count { it.part != ToDoPart.WORTH_A_LOOK },
            groups,
            lines(putOff.sortedWith(ORDER).take(SHOWN)),
            all.size - shown.size,
        )
    }

    /** The number on the icon. */
    suspend fun number(people: Set<Long>): Int =
        shownTo(queries.questions(today()), people).count { it.putOffUntil == null && it.part != ToDoPart.WORTH_A_LOOK }

    /** The first question about one of the records of a transaction, if there is one. */
    suspend fun aboutTransaction(transaction: Long): QuestionPageRef? =
        queries
            .aboutTransaction(transaction, today())
            .firstOrNull()
            ?.let { QuestionPageRef(it.ref) }

    /** The questions about any of [records], those that settle the most first, each with the records it is about. */
    suspend fun linesAbout(records: Set<Long>): List<Pair<ToDoLine, Set<Long>>> {
        if (records.isEmpty()) return emptyList()
        val about =
            queries
                .questions(today())
                .filter { question -> question.records.any { it in records } }
                .sortedWith(ORDER)
        return lines(about).zip(about.map { it.records.toSet() })
    }

    /** The question about an event that isn't counted, or null if it is counted by now. */
    suspend fun aboutEvent(record: Long): QuestionPageRef? = queries.aboutEvent(record)?.let { QuestionPageRef(it) }

    /**
     * Null if the question has been answered, or is gone. [payments] of what it is about are shown, and the one after it
     * is none of [skip], which are being saved.
     */
    suspend fun question(
        ref: QuestionRef,
        payments: Int = PAYMENTS_SHOWN,
        skip: Set<QuestionRef> = emptySet(),
    ): QuestionPage? {
        val all = queries.questions(today(), pay = true)
        val question = all.firstOrNull { it.ref == ref } ?: return null
        val open =
            all
                .filter { it.putOffUntil == null && (it.ref == ref || it.ref !in skip) }
                .sortedWith(compareBy<Question> { it.part }.then(ORDER))
                .accountsFirst()
        val at = open.indexOfFirst { it.ref == ref }
        val next = (open.drop(at + 1) + open.take(maxOf(at, 0))).firstOrNull { it.ref != ref }
        val records = queries.records(question.records)
        val assets = database.repositories.assets.assets()
        val decimals = assets.associate { it.id to (it.decimals?.toInt() ?: 0) }
        val owned = queries.owners().keys
        val suggested = if (question.subject is QuestionSubject.Gap) database.suggestedAnswers() else emptyList()
        // The accounts that are ours are the likely answers, so they come first.
        val accounts = accountPicks(database.read.queriesQueries.allAccountNames()).sortedBy { it.id !in owned }
        val context = PageContext(records, decimals, assets.map { Pick(it.id, it.symbol) }, accounts, suggested, database, joining)
        return context
            .page(question, records.take(payments))
            .copy(more = records.size - payments, next = next?.let { QuestionPageRef(it.ref) })
    }

    /** Saves [answer]. What it changes beyond the payments of [shown], which are on the page, is shown first. */
    suspend fun answer(
        answer: Answer,
        shown: Collection<Long?>,
    ): Outcome =
        withContext(ioDispatcher) {
            val preview =
                try {
                    if (answer.showFirst) {
                        ledger.previewOnCopy(request(answer))
                    } else {
                        ledger.applyUnlessMoreOnCopy(request(answer), shown.filterNotNullTo(mutableSetOf()))
                    }
                } catch (refused: IllegalArgumentException) {
                    return@withContext Outcome.Refused(refused.message.orEmpty())
                }
            outcome(preview)
        }

    /** As [answer], for a save that nobody waits for: it can be undone, and one that goes further asks. */
    suspend fun saveLater(
        answer: Answer,
        shown: Collection<Long?>,
    ): SaveOutcome<List<String>> =
        withContext(ioDispatcher) {
            val preview = ledger.applyUnlessMoreOnCopy(request(answer), shown.filterNotNullTo(mutableSetOf()))
            val report = preview.report
            when (report.status) {
                RequestStatus.SAVED -> saved()
                RequestStatus.READY -> SaveOutcome.Asks(consequences(report)) { confirmed(preview) }
                else -> refused(report.problems)
            }
        }

    /** An answer that names an account or an asset that isn't in the app, which makes it. */
    fun newAnswer(
        new: NewThing,
        name: String,
    ): Answer? =
        name.trim().takeIf { it.isNotEmpty() }?.let {
            Answer(it, edits = listOf(Edit.Create(new.kind, it, new.facts)), showFirst = true)
        }

    private fun request(answer: Answer): ImportRequest =
        ImportRequest(
            time = stamp(),
            edits = answer.edits,
            decisions = answer.decisions,
            typed = answer.typed,
            sourceChanges = answer.removes.associateWith { SourceChange.REMOVE },
        )

    private suspend fun confirmed(preview: Change): SaveOutcome<List<String>> =
        withContext(ioDispatcher) {
            val report = preview.confirm()
            if (report.status == RequestStatus.SAVED) {
                saved()
            } else {
                refused(report.problems.ifEmpty { listOf("Something was saved meanwhile. Try again") })
            }
        }

    private fun refused(problems: List<String>) = SaveOutcome.Refused(problems.joinToString(" ").ifEmpty { "It could not be done" })

    /** With the undo of the change that was just saved. */
    private suspend fun saved(): SaveOutcome<List<String>> {
        val change =
            database.read.ledgerQueries
                .lastChange()
                .awaitAsOne()
        return SaveOutcome.Saved(
            undo = {
                withContext(ioDispatcher) {
                    val report = database.applyRequest(database.undoRequest(change, stamp()))
                    if (report.status == RequestStatus.SAVED) SaveOutcome.Saved() else refused(report.problems)
                }
            },
        )
    }

    /**
     * What the amounts that were typed into [form] answer, or null while none is filled in or one of them is wrong. A
     * part goes to [account], else to the fee account of the one that paid. Another event is received in [asset].
     */
    fun typedAnswer(
        form: GapForm,
        typed: Map<Long, String>,
        account: Long?,
        asset: Long?,
    ): Answer? {
        val into =
            when {
                account != null -> AnswerAccount.Known(account)
                form.payer == null -> null
                form.part -> AnswerAccount.Fees(form.payer)
                else -> AnswerAccount.Known(form.payer)
            } ?: return null
        val of = (if (form.part) form.sentAsset else asset) ?: return null
        // Another event is in another asset: the same money would not have been exchanged.
        if (!form.part && of == form.sentAsset) return null
        val amounts = form.lines.associate { it.record to typedAmount(typed[it.record].orEmpty()) }
        if (amounts.values.any { it is TypedAmount.Wrong }) return null
        val decisions =
            amounts.mapNotNull { [record, amount] ->
                // The money that was missing arrives where it went.
                val value = (amount as? TypedAmount.Amount)?.value?.takeIf { it > BigDecimal.ZERO } ?: return@mapNotNull null
                RequestDecision.AnswerGap(record, form.name, listOf(AnswerLine(into, of, value)))
            }
        return if (decisions.isEmpty()) null else Answer("Save", decisions = decisions)
    }

    /** That nothing is missing from any line of [form]. */
    fun nothingMissing(form: GapForm): Answer =
        Answer("None had one", decisions = form.lines.map { RequestDecision.NothingMissing(it.record, form.name) })

    suspend fun putOff(
        ref: QuestionRef,
        length: PutOff,
    ) {
        database.putOffQuestion(ref, today().plus(length.period), today())
    }

    /** The day that [PutOff] offers no button for. Null if [date] isn't one after today. */
    fun putOffDay(date: String): LocalDate? = typedDate(date, today())?.takeIf { it > today() }

    suspend fun putOffUntil(
        ref: QuestionRef,
        until: LocalDate,
    ) {
        database.putOffQuestion(ref, until, today())
    }

    fun currentDay(): LocalDate = today()

    /** What the ticked [pairs] answer: each of them is one payment. */
    fun pairsAnswer(
        pairs: List<PairLine>,
        ticked: Set<Int>,
    ): Answer? {
        val chosen = pairs.filterIndexed { index, _ -> index in ticked }
        if (chosen.isEmpty()) return null
        // Each pair numbers what it types from nothing, so the numbers are moved on as they are put together.
        val typed = mutableListOf<TypedRecord>()
        val decisions =
            chosen.flatMap { line ->
                val at = typed.size
                typed += line.yes.typed
                line.yes.decisions.map { decision ->
                    if (decision is RequestDecision.SameEvent && decision.record == typedRecordId(0)) {
                        decision.copy(record = typedRecordId(at))
                    } else {
                        decision
                    }
                }
            }
        return Answer("Yes to ${chosen.size}", decisions = decisions, typed = typed, showFirst = true)
    }

    /** That none of [pairs] is one payment. */
    fun noPairs(pairs: List<PairLine>): Answer =
        Answer(
            "No, none of them is",
            decisions = pairs.map { RequestDecision.SameEvent(it.records.first(), it.records.last(), false) },
            showFirst = true,
        )

    /** The last change, to say later what has answered a question since. */
    suspend fun latestChange(): Long =
        database.read.ledgerQueries
            .lastChange()
            .awaitAsOne()

    /** What answered a question, if anything was saved after [since]. */
    suspend fun answeredBy(since: Long): String? {
        val change = HistoryQueries(database).changes(1, after = since).firstOrNull() ?: return null
        val names = change.sourceNames
        return if (names.isEmpty()) "a change made on ${change.device}" else "adding ${names.joinToString(" and ")}"
    }

    suspend fun askAgain(ref: QuestionRef) {
        database.askQuestionAgain(ref)
    }

    private fun outcome(preview: Change): Outcome =
        when (preview.report.status) {
            RequestStatus.SAVED -> {
                Outcome.Saved
            }

            RequestStatus.READY -> {
                Outcome.Ask(
                    Preview("Save this answer", consequences(preview.report)) {
                        val report = withContext(ioDispatcher) { preview.confirm() }
                        if (report.status == RequestStatus.SAVED) {
                            null
                        } else {
                            report.problems.firstOrNull() ?: "Something was saved meanwhile. Try again"
                        }
                    },
                )
            }

            else -> {
                Outcome.Refused(
                    preview.report.problems
                        .joinToString(" ")
                        .ifEmpty { "It could not be done" },
                )
            }
        }

    /** What [people] see: everything of no known account, and what is about an account of theirs. */
    private suspend fun shownTo(
        questions: List<Question>,
        people: Set<Long>,
    ): List<Question> {
        if (people.isEmpty()) return questions
        val owners = queries.owners()
        return questions.filter { question ->
            question.accounts.isEmpty() || question.accounts.any { owners[it].orEmpty().any { person -> person in people } }
        }
    }

    private suspend fun lines(questions: List<Question>): List<ToDoLine> {
        val records = queries.records(questions.mapNotNull { it.records.firstOrNull() }).associateBy(QuestionRecord::id)
        val decimals =
            database.repositories.assets
                .assets()
                .associate { it.id to (it.decimals?.toInt() ?: 0) }
        return questions.map { ToDoLine(QuestionPageRef(it.ref), title(it, records, decimals), about(it, records)) }
    }
}

private val Question.part: ToDoPart
    get() {
        if (kind == QuestionKind.SOURCE) return ToDoPart.NOT_ADDED
        val names = kind == QuestionKind.SAME_ACCOUNT && (subject as QuestionSubject.SameAccount).suggestion.records.isEmpty()
        if (kind == QuestionKind.PAY) return ToDoPart.WORTH_A_LOOK
        return if (names) ToDoPart.WORTH_A_LOOK else ToDoPart.NOT_SETTLED
    }

/**
 * "Are these one account?" comes before the payments that led to it: one yes settles all of them. They follow it, and
 * stand on their own once it is answered.
 */
private fun List<Question>.accountsFirst(): List<Question> {
    val accounts = filter { (it.subject as? QuestionSubject.SameAccount)?.suggestion?.records?.isNotEmpty() == true }
    if (accounts.isEmpty()) return this
    val after =
        filter { it.kind == QuestionKind.SAME_EVENT || it.kind == QuestionKind.SET_ASIDE }
            .mapNotNull { question ->
                accounts
                    .firstOrNull { account -> question.records.any { it in account.records } }
                    ?.let { it.ref to question }
            }.groupBy({ it.first }, { it.second })
    val moved = after.values.flatten().mapTo(mutableSetOf()) { it.ref }
    return filterNot { it.ref in moved }.flatMap { listOf(it) + after[it.ref].orEmpty() }
}

/** Those that settle the most payments first, then the newest. */
private val ORDER = compareByDescending<Question> { it.settles }.thenByDescending { it.date }.thenBy { it.ref.subject }
