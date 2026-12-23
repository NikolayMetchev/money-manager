package com.moneymanager.pages.todo

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.AnswerAccount
import com.moneymanager.core.engine.AnswerLine
import com.moneymanager.core.engine.ImportPreview
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.QuestionKind
import com.moneymanager.core.engine.QuestionRef
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.applyUnlessMore
import com.moneymanager.core.engine.askQuestionAgain
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.engine.putOffQuestion
import com.moneymanager.core.engine.suggestedAnswers
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.Question
import com.moneymanager.core.queries.QuestionRecord
import com.moneymanager.core.queries.QuestionSubject
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.ToDoQueries
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.Preview
import com.moneymanager.pages.parts.TypedAmount
import com.moneymanager.pages.parts.typedAmount
import com.moneymanager.pages.why.consequences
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
 * The pages of To do. They read through `core/queries`, and hand the engine one request for each answer. Which questions
 * a person put off is a setting.
 */
class ToDoPages(
    private val database: MoneyManagerDatabase,
    private val today: () -> LocalDate,
    private val stamp: () -> ChangeStamp,
) {
    private val queries = ToDoQueries(database)
    private val setup = SetupQueries(database)

    /** The questions about [account], or all of them, for the things of [people]. */
    suspend fun list(
        people: Set<Long>,
        account: Long? = null,
    ): ToDoList {
        val all = queries.questions(today()).filter { account == null || account in it.accounts }
        val shown = shownTo(all, people)
        val [putOff, open] = shown.partition { it.putOffUntil != null }
        val groups =
            ToDoPart.entries.mapNotNull { part ->
                val of = open.filter { it.part == part }.sortedWith(ORDER)
                if (of.isEmpty()) null else ToDoGroup(part, lines(of.take(SHOWN)), of.size)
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

    /** Null if the question has been answered, or is gone. */
    suspend fun question(ref: QuestionRef): QuestionPage? {
        val all = queries.questions(today())
        val question = all.firstOrNull { it.ref == ref } ?: return null
        val open = all.filter { it.putOffUntil == null }.sortedWith(compareBy<Question> { it.part }.then(ORDER))
        val at = open.indexOfFirst { it.ref == ref }
        val next = (open.drop(at + 1) + open.take(maxOf(at, 0))).firstOrNull { it.ref != ref }
        val records = queries.records(question.records)
        val assets = setup.assets()
        val decimals = assets.associate { it.id to (it.decimals?.toInt() ?: 0) }
        val owned = queries.owners().keys
        val suggested = if (question.subject is QuestionSubject.Gap) database.suggestedAnswers() else emptyList()
        // The accounts that are ours are the likely answers, so they come first.
        val accounts = accountPicks(database.queriesQueries.allAccountNames()).sortedBy { it.id !in owned }
        val context = PageContext(records, decimals, assets.map { Pick(it.id, it.symbol) }, accounts, suggested, database)
        return context
            .page(question, records.take(PAYMENTS_SHOWN))
            .copy(more = records.size - PAYMENTS_SHOWN, next = next?.let { QuestionPageRef(it.ref) })
    }

    /** Saves [answer]. What it changes beyond the payments of [shown], which are on the page, is shown first. */
    suspend fun answer(
        answer: Answer,
        shown: Collection<Long?>,
    ): Outcome =
        withContext(ioDispatcher) {
            val request = ImportRequest(time = stamp(), edits = answer.edits, decisions = answer.decisions)
            val preview =
                try {
                    if (answer.showFirst) {
                        database.previewRequest(request)
                    } else {
                        database.applyUnlessMore(request, shown.filterNotNullTo(mutableSetOf()))
                    }
                } catch (refused: IllegalArgumentException) {
                    return@withContext Outcome.Refused(refused.message.orEmpty())
                }
            outcome("Save this answer", preview)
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

    suspend fun askAgain(ref: QuestionRef) {
        database.askQuestionAgain(ref)
    }

    private fun outcome(
        title: String,
        preview: ImportPreview,
    ): Outcome =
        when (preview.report.status) {
            RequestStatus.SAVED -> {
                Outcome.Saved
            }

            RequestStatus.READY -> {
                Outcome.Ask(
                    Preview(title, consequences(preview.report)) {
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
        val decimals = setup.assets().associate { it.id to (it.decimals?.toInt() ?: 0) }
        return questions.map { ToDoLine(QuestionPageRef(it.ref), title(it, records, decimals), about(it, records)) }
    }
}

private val Question.part: ToDoPart
    get() {
        val names = kind == QuestionKind.SAME_ACCOUNT && (subject as QuestionSubject.SameAccount).suggestion.records.isEmpty()
        return if (names) ToDoPart.WORTH_A_LOOK else ToDoPart.NOT_SETTLED
    }

/** Those that settle the most payments first, then the newest. */
private val ORDER = compareByDescending<Question> { it.settles }.thenByDescending { it.date }.thenBy { it.ref.subject }
