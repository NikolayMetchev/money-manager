package com.moneymanager.pages.transactions

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.AnswerAccount
import com.moneymanager.core.engine.ImportPreview
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.TypedLine
import com.moneymanager.core.engine.TypedRecord
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.applyUnlessMore
import com.moneymanager.core.engine.explainTransaction
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.engine.typedRecordId
import com.moneymanager.core.engine.undoRequest
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.AssetKey
import com.moneymanager.core.queries.CategoryNode
import com.moneymanager.core.queries.DetailQueries
import com.moneymanager.core.queries.LegDetail
import com.moneymanager.core.queries.LikelyQueries
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.SourceQueries
import com.moneymanager.core.queries.SpendingQueries
import com.moneymanager.core.queries.TransactionDetail
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.core.queries.WhyQueries
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.parts.SaveOutcome
import com.moneymanager.pages.parts.SaveQueue
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.TypedAmount
import com.moneymanager.pages.parts.figure
import com.moneymanager.pages.parts.timeText
import com.moneymanager.pages.parts.typedAmount
import com.moneymanager.pages.parts.typedDate
import com.moneymanager.pages.parts.typedTime
import com.moneymanager.pages.why.consequences
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

private const val MOST_SOURCES = 500
private const val ISO_DATE_LENGTH = 10

/** Stands for the payment that is being added, as a key of [TransactionPages.saves]. */
const val ADDING = -1L

data class AccountChoice(
    val key: AccountKey,
    val name: String,
)

data class AssetChoice(
    val key: AssetKey,
    val symbol: String,
) {
    val id: Long? get() = (key as? AssetKey.Linked)?.id
}

data class SourceChoice(
    val id: Long,
    val name: String,
)

/** What a filter and a form can be given. */
data class Choices(
    val accounts: List<AccountChoice> = emptyList(),
    val assets: List<AssetChoice> = emptyList(),
    val categories: List<CategoryNode> = emptyList(),
    val sources: List<SourceChoice> = emptyList(),
    val details: List<String> = emptyList(),
)

/** A form as it was opened. */
data class OpenForm(
    /** Null to add one. */
    val transaction: Long?,
    val form: PaymentForm,
    /** Set when this one's accounts and amount can't be changed with the form. */
    val locked: String? = null,
)

/** What the page of a transaction can do, beyond saying why. */
data class TransactionActions(
    val id: Long,
    val voided: Boolean,
    val category: String?,
    /** The purchase that it refunds, as the list names it. */
    val refundOf: RowModel?,
    val refunds: List<RowModel>,
    /** Money came back, so it may refund a purchase. */
    val mayRefund: Boolean,
)

/** A purchase that a refund may be of. */
data class Purchase(
    val row: RowModel,
    val refunded: String,
)

/**
 * The Transactions place: its list, the form of a payment and what its page can do. It reads through `core/queries` and
 * hands the engine one request for each action. Saves are done one after another on [scope], and nothing waits for them.
 */
class TransactionPages(
    private val database: MoneyManagerDatabase,
    private val stamp: () -> ChangeStamp,
    scope: CoroutineScope,
    private val zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
    private val dispatcher: CoroutineDispatcher = ioDispatcher,
) {
    private val queries = TransactionQueries(database)
    private val details = DetailQueries(database)

    val list = TransactionList(queries, dispatcher)

    val joining = Joining(database, stamp, dispatcher)

    /** By the transaction, or [ADDING]. What a question shows is what else would change. */
    val saves = SaveQueue<Long, List<String>>(scope)

    suspend fun choices(): Choices =
        withContext(dispatcher) {
            val accounts =
                AccountQueries(database)
                    .snapshot()
                    .accounts
                    .filter { it.comparison == null }
                    .map { AccountChoice(it.account.key, it.account.name) }
                    .sortedBy { it.name.lowercase() }
            Choices(
                accounts,
                SetupQueries(database).assets().map { AssetChoice(AssetKey.Linked(it.id), it.symbol) }.sortedBy { it.symbol },
                SpendingQueries(database).categories().sortedBy { it.name.lowercase() },
                SourceQueries(database)
                    .list(MOST_SOURCES)
                    .filter { it.name.isNotEmpty() && !it.removed }
                    .map { SourceChoice(it.id, it.name) },
                details.attributeNames(),
            )
        }

    /** The category that the last payment to [account] was given. */
    suspend fun suggestedCategory(account: Long): Long? = withContext(dispatcher) { details.lastCategory(account)?.id }

    /** Null if [transaction] is gone. */
    suspend fun openForm(
        transaction: Long?,
        today: LocalDate,
    ): OpenForm? =
        withContext(dispatcher) {
            if (transaction == null) return@withContext OpenForm(null, PaymentForm(date = today.toString()))
            val detail = details.transaction(transaction) ?: return@withContext null
            val sides = sides(detail)
            val time =
                queries
                    .rowsOf(listOf(transaction))
                    .singleOrNull()
                    ?.time
                    ?.toLocalDateTime(zone)
                    ?.time
            OpenForm(
                transaction,
                PaymentForm(
                    date = detail.date.take(ISO_DATE_LENGTH),
                    time = time?.let(::timeText).orEmpty(),
                    description = detail.description,
                    from = sides?.first?.let(::formAccount),
                    to = sides?.second?.let(::formAccount),
                    amount =
                        sides
                            ?.second
                            ?.leg
                            ?.amount
                            ?.toString()
                            .orEmpty(),
                    asset = sides?.second?.let { (it.leg.asset.key as? AssetKey.Linked)?.id },
                    category = detail.category?.id,
                    details = detail.attributes.map { FormDetail(it.type, it.value) },
                ),
                locked =
                    "The accounts and amounts of one with more than two sides can't be changed here yet"
                        .takeIf { sides == null },
            )
        }

    /** The side that gave and the side that received, if that is all there is. */
    private fun sides(detail: TransactionDetail): Pair<LegDetail, LegDetail>? {
        if (detail.legs.size != 2 || detail.exchanged.isNotEmpty()) return null
        val [gave, got] = detail.legs.sortedBy { it.leg.amount }
        val plain = gave.leg.asset == got.leg.asset && (gave.leg.amount + got.leg.amount).compareTo(BigDecimal.ZERO) == 0
        return (gave to got).takeIf { plain && got.leg.amount > BigDecimal.ZERO }
    }

    private fun formAccount(leg: LegDetail): FormAccount =
        when (val key = leg.leg.account.key) {
            is AccountKey.Linked -> FormAccount.Known(key.id, leg.leg.account.name)
            else -> FormAccount.Typed(leg.leg.account.name)
        }

    /** Why [form] can't be saved, as far as the form can tell before it closes. */
    fun problems(
        open: OpenForm,
        form: PaymentForm,
        today: LocalDate,
    ): FormProblems {
        val sides = open.locked == null
        return FormProblems(
            date = if (typedDate(form.date, today) == null) "This isn't a date" else null,
            time = if (form.time.isNotBlank() && typedTime(form.time) == null) "This isn't a time" else null,
            description =
                "A description can't be taken away".takeIf {
                    open.transaction != null && form.description.isBlank() && open.form.description.isNotBlank()
                },
            from = "Choose the account that paid".takeIf { sides && form.from == null },
            to =
                when {
                    sides && form.to == null -> "Choose who was paid"
                    sides && form.to == form.from -> "It can't go to where it came from"
                    else -> null
                },
            amount = if (sides) amountProblem(form.amount) else null,
            asset = "Choose what it was in".takeIf { sides && form.asset == null },
        )
    }

    private fun amountProblem(text: String): String? =
        when (val typed = typedAmount(text)) {
            TypedAmount.Empty -> "Type an amount"
            is TypedAmount.Wrong -> typed.reason
            is TypedAmount.Amount -> "Type an amount above zero".takeIf { typed.value <= BigDecimal.ZERO }
        }

    /** Saves what [form] changed of [open], if anything. [form] has no [problems]. */
    fun save(
        open: OpenForm,
        form: PaymentForm,
        today: LocalDate,
    ) {
        if (form == open.form && open.transaction != null) return
        saves.save(open.transaction ?: ADDING) {
            val id = open.transaction
            val request = if (id == null) added(form, today) else changed(id, open, form, today)
            if (request == null) SaveOutcome.Saved() else outcome(request, id)
        }
    }

    private fun time(
        form: PaymentForm,
        today: LocalDate,
    ): EventTime {
        val date = requireNotNull(typedDate(form.date, today)) { "This isn't a date" }
        val time = form.time.takeIf { it.isNotBlank() }?.let(::typedTime) ?: return EventTime.DateOnly(date)
        return EventTime.Exact(date.atTime(time).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE))
    }

    private fun ends(form: PaymentForm) = Triple(form.from, form.to, form.asset)

    private fun amount(form: PaymentForm): BigDecimal = (typedAmount(form.amount) as TypedAmount.Amount).value

    private fun answer(account: FormAccount): AnswerAccount =
        when (account) {
            is FormAccount.Known -> AnswerAccount.Known(account.id)
            is FormAccount.Typed -> AnswerAccount.New(account.name.trim())
        }

    private fun attributes(form: PaymentForm): Map<String, String> =
        form.details.filter { it.name.isNotBlank() && it.value.isNotBlank() }.associate { it.name.trim() to it.value.trim() }

    private fun added(
        form: PaymentForm,
        today: LocalDate,
    ): ImportRequest {
        val asset = requireNotNull(form.asset)
        val amount = amount(form)
        val record =
            TypedRecord(
                time(form, today),
                form.description.trim(),
                listOf(
                    TypedLine(answer(requireNotNull(form.from)), asset, -amount),
                    TypedLine(answer(requireNotNull(form.to)), asset, amount),
                ),
                attributes(form),
            )
        val category = form.category?.let { RequestDecision.Categorise(listOf(typedRecordId(0)), it) }
        return ImportRequest(time = stamp(), typed = listOf(record), decisions = listOfNotNull(category))
    }

    private suspend fun changed(
        id: Long,
        open: OpenForm,
        form: PaymentForm,
        today: LocalDate,
    ): ImportRequest? {
        val detail = requireNotNull(details.transaction(id)) { "This payment is gone" }
        val records = detail.records.map { it.id }
        val was = open.form
        val decisions = mutableListOf<RequestDecision>()
        val typed = mutableListOf<TypedRecord>()
        val content =
            detail.typed
                .singleOrNull()
                ?.takeIf { records.size == 1 }
                ?.content
        val moneyChanged = open.locked == null && (ends(form) != ends(was) || amount(form) != amount(was))
        val timeChanged = form.date != was.date || form.time != was.time
        val descriptionChanged = form.description != was.description
        val changed = moneyChanged || timeChanged || descriptionChanged
        if (content != null && changed) {
            // What only a person typed is typed again, so that nothing has to overrule it.
            val lines =
                if (!moneyChanged) {
                    content.lines
                } else {
                    content.lines.map { line ->
                        val out = line.amount < BigDecimal.ZERO
                        line.copy(
                            account = answer(requireNotNull(if (out) form.from else form.to)),
                            asset = requireNotNull(form.asset),
                            amount = if (out) -amount(form) else amount(form),
                        )
                    }
                }
            typed +=
                content.copy(
                    time = if (timeChanged) time(form, today) else content.time,
                    description = form.description.trim(),
                    lines = lines,
                )
        } else {
            if (timeChanged) {
                val time = time(form, today)
                val dating = (detail.supporting.map { it.record } + records.take(1)).distinct()
                dating.forEach { decisions += RequestDecision.CorrectDate(it, time) }
            }
            if (descriptionChanged) decisions += RequestDecision.CorrectDescription(records.first(), form.description.trim())
            if (moneyChanged) decisions += moneyDecisions(detail, was, form)
        }
        if (form.category != was.category) decisions += RequestDecision.Categorise(records, form.category)
        val before = attributes(was)
        val after = attributes(form)
        for (name in before.keys - after.keys) decisions += RequestDecision.RemoveAttribute(records, name)
        for ([name, value] in after) if (before[name] != value) decisions += RequestDecision.SetAttribute(records, name, value)
        if (decisions.isEmpty() && typed.isEmpty()) return null
        return ImportRequest(time = stamp(), typed = typed, decisions = decisions)
    }

    private fun moneyDecisions(
        detail: TransactionDetail,
        was: PaymentForm,
        form: PaymentForm,
    ): List<RequestDecision> {
        val [gave, got] = requireNotNull(sides(detail)) { "This payment has changed. Open it again" }

        fun line(leg: LegDetail): Long =
            requireNotNull(detail.supporting.firstOrNull { it.leg == leg.leg.id }) { "Nothing says this amount" }.line
        val decisions = mutableListOf<RequestDecision>()
        if (form.from != was.from) decisions += RequestDecision.CorrectAccount(line(gave), answer(requireNotNull(form.from)))
        if (form.to != was.to) decisions += RequestDecision.CorrectAccount(line(got), answer(requireNotNull(form.to)))
        if (form.asset != was.asset) {
            val asset = requireNotNull(form.asset)
            decisions += RequestDecision.CorrectAsset(line(gave), asset)
            decisions += RequestDecision.CorrectAsset(line(got), asset)
        }
        if (amount(form) != amount(was)) {
            decisions += RequestDecision.CorrectAmounts(mapOf(line(gave) to -amount(form), line(got) to amount(form)))
        }
        return decisions
    }

    /**
     * Saves [request] if only the transaction [id], or the one being added, changes with it. Otherwise it asks first.
     */
    private suspend fun outcome(
        request: ImportRequest,
        id: Long?,
    ): SaveOutcome<List<String>> =
        withContext(dispatcher) {
            val preview =
                if (id != null) database.applyUnlessMore(request, setOf(id)) else database.previewRequest(request)
            val report = preview.report
            when {
                report.status == RequestStatus.SAVED -> saved(id)
                report.status != RequestStatus.READY -> refused(report.problems)
                id == null && report.transactionsChanged.isEmpty() && report.transactionsRemoved.isEmpty() -> confirm(preview, null)
                else -> SaveOutcome.Asks(consequences(report)) { confirm(preview, id) }
            }
        }

    private suspend fun confirm(
        preview: ImportPreview,
        id: Long?,
    ): SaveOutcome<List<String>> =
        withContext(dispatcher) {
            val report = preview.confirm()
            if (report.status == RequestStatus.SAVED) {
                saved(id ?: report.transactionsMade.singleOrNull())
            } else {
                refused(report.problems.ifEmpty { listOf("Something was saved meanwhile. Try again") })
            }
        }

    private fun refused(problems: List<String>) = SaveOutcome.Refused(problems.joinToString(" ").ifEmpty { "It could not be done" })

    /** With the undo of the change that was just made to [transaction]. */
    private suspend fun saved(transaction: Long?): SaveOutcome<List<String>> {
        val change =
            transaction?.let { WhyQueries(database).history(it).firstOrNull() }?.cause?.change
                ?: return SaveOutcome.Saved()
        return SaveOutcome.Saved(
            undo = {
                withContext(dispatcher) {
                    val report = database.applyRequest(database.undoRequest(change, stamp()))
                    if (report.status == RequestStatus.SAVED) SaveOutcome.Saved() else refused(report.problems)
                }
            },
        )
    }

    suspend fun actions(transaction: Long): TransactionActions? =
        withContext(dispatcher) {
            val detail = details.transaction(transaction) ?: return@withContext null
            val linked = queries.rowsOf(listOfNotNull(detail.refundOf) + detail.refunds).associateBy { it.id }
            val row = queries.rowsOf(listOf(transaction)).singleOrNull() ?: return@withContext null
            TransactionActions(
                transaction,
                detail.voidReason != null,
                detail.category?.name,
                detail.refundOf?.let(linked::get)?.let { rowModel(it) },
                detail.refunds.mapNotNull(linked::get).map { rowModel(it) },
                mayRefund = row.changes.any { it.value > BigDecimal.ZERO } && !row.exchange && detail.refunds.isEmpty(),
            )
        }

    /** The purchases that [refund] may be of, the likeliest first. */
    suspend fun purchases(refund: Long): List<Purchase> =
        withContext(dispatcher) {
            LikelyQueries(database).purchases(refund).map { likely ->
                val refunded =
                    likely.refunded.takeIf { it > BigDecimal.ZERO }?.let { amount ->
                        val asset =
                            likely.row.legs
                                .first()
                                .asset.symbol
                        "${figure(amount, asset, signs = Signs.NONE)} of it has been refunded"
                    }
                Purchase(rowModel(likely.row), refunded.orEmpty())
            }
        }

    fun categorise(
        transaction: Long,
        category: Long?,
    ) = act(transaction) { detail -> listOf(RequestDecision.Categorise(detail.records.map { it.id }, category)) }

    fun didNotHappen(
        transaction: Long,
        reason: String,
    ) = act(transaction) { detail -> listOf(RequestDecision.Void(detail.records.first().id, reason.trim())) }

    /** It did happen: what a person said is taken back, and what a source said is overruled. */
    fun happened(transaction: Long) =
        act(transaction) { detail ->
            val decision = database.explainTransaction(transaction)?.happened?.decision
            listOf(
                if (decision != null) {
                    RequestDecision.Withdraw(decision)
                } else {
                    RequestDecision.Happened(detail.records.first().id)
                },
            )
        }

    /** [transaction] refunds [purchase], or no longer does. */
    fun refund(
        transaction: Long,
        purchase: Long,
        refunds: Boolean = true,
    ) = act(transaction) { detail ->
        val bought = requireNotNull(details.transaction(purchase)) { "That purchase is gone" }
        listOf(
            RequestDecision.Refund(
                detail.records.first().id,
                bought.records.first().id,
                refunds,
            ),
        )
    }

    private fun act(
        transaction: Long,
        decisions: suspend (TransactionDetail) -> List<RequestDecision>,
    ) = saves.save(transaction) {
        val request =
            withContext(dispatcher) {
                val detail = requireNotNull(details.transaction(transaction)) { "This payment is gone" }
                ImportRequest(time = stamp(), decisions = decisions(detail))
            }
        outcome(request, transaction)
    }
}
