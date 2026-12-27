package com.moneymanager.presenter.transactions

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.setup.CategoryNode
import com.moneymanager.importdirectory.Change
import com.moneymanager.importdirectory.applyUnlessMoreOnCopy
import com.moneymanager.importdirectory.previewOnCopy
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.explainTransaction
import com.moneymanager.importer.undoRequest
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.figure
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.why.called
import com.moneymanager.presenter.why.consequences
import com.moneymanager.query.CategoryName
import com.moneymanager.query.DetailQueries
import com.moneymanager.query.LikelyQueries
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.TransactionDetail
import com.moneymanager.query.TransactionFilter
import com.moneymanager.query.TransactionQueries
import com.moneymanager.query.WhyQueries
import com.moneymanager.query.records
import com.moneymanager.query.totals
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

private const val MOST_SOURCES = 500
private const val SAME_DAYS = 3
private const val MOST_SAME = 3
private const val NEW_PAYMENT_TRIES = 3

/** How many of the chosen payments, and of those they went to, a category is suggested from. */
private const val SUGGEST_FROM = 500
private const val MOST_PAYEES = 20

/** Stands for the payment that is being added, as a key of [TransactionPages.saves]. */
const val ADDING = -1L

/** Stands for a change of many payments at once, as a key of [TransactionPages.saves]. */
const val MANY = -2L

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

/** What the page of a transaction can do, beyond saying why. */
data class TransactionActions(
    val id: Long,
    val voided: Boolean,
    val category: CategoryName?,
    /** The day it happened, whose month the category is looked at in. */
    val day: LocalDate,
    /** The purchase that it refunds, as the list names it. */
    val refundOf: RowModel?,
    val refunds: List<RowModel>,
    /** Money came back, so it may refund a purchase. */
    val mayRefund: Boolean,
    /** Only a person typed it, so it can be taken away. */
    val typed: Boolean = false,
)

/** A payment that looks like the one that is being added. */
data class AlreadyThere(
    val transaction: Long,
    /** "Santander already lists 50.00 GBP to Tesco on 28 April 2026". */
    val words: String,
)

/** A purchase that a refund may be of. */
data class Purchase(
    val row: RowModel,
    val refunded: String,
)

/**
 * The Transactions place: its list, the form of a payment and what its page can do. It reads through `app/query` and
 * hands the engine one request for each action. Saves are done one after another in one of [queues], and nothing waits for them.
 */
class TransactionPages(
    private val ledger: Ledger,
    private val stamp: () -> ChangeStamp,
    queues: SaveQueues,
    private val zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
    private val dispatcher: CoroutineDispatcher = ioDispatcher,
) {
    private val database = ledger.database
    private val queries = TransactionQueries(database)
    private val details = DetailQueries(database)

    val list = TransactionList(queries, dispatcher)

    val joining = Joining(ledger, stamp, dispatcher)

    /** By the transaction, or [ADDING]. What a question shows is what else would change. */
    val saves = queues.queue<Long, List<String>>()

    suspend fun choices(): Choices =
        withContext(dispatcher) {
            val accounts =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .filter { it.comparison == null }
                    .map { AccountChoice(it.account.key, it.account.name) }
                    .sortedBy { it.name.lowercase() }
            Choices(
                accounts,
                database.repositories.assets
                    .assets()
                    .map { AssetChoice(AssetKey.Linked(it.id), it.symbol) }
                    .sortedBy { it.symbol },
                database.repositories.categories
                    .nodes()
                    .sortedBy { it.name.lowercase() },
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
            val time =
                queries
                    .rowsOf(listOf(transaction))
                    .singleOrNull()
                    ?.time
                    ?.toLocalDateTime(zone)
                    ?.time
            val lines = detail.records.flatMap { record -> record.lines.map { it.id } }
            val symbols =
                database.repositories.assets
                    .assets()
                    .associate { it.symbol to it.id }
            openForm(detail, time, details.corrections(detail.records.map { it.id }, lines), symbols, zone)
        }

    /** Why [form] can't be saved, as far as the form can tell before it closes. */
    fun problems(
        open: OpenForm,
        form: PaymentForm,
        today: LocalDate,
        symbol: (Long) -> String = { "" },
    ): FormProblems = formProblems(open, form, today, symbol)

    /**
     * What to ask before saving: a changed account that other payments are on too. Null when the save changes only this
     * payment's accounts, or an account of ours, whose payments are its own statement's.
     */
    suspend fun accountScope(
        open: OpenForm,
        form: PaymentForm,
    ): AccountScope? =
        withContext(dispatcher) {
            val id = open.transaction ?: return@withContext null
            val detail = details.transaction(id) ?: return@withContext null
            val shape = Shape(detail)
            val now = (form.gave + form.received).associateBy { it.leg }
            val own =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .filter { it.own }
                    .map { it.account.key }
                    .toSet()
            (open.form.gave + open.form.received).firstNotNullOfOrNull { old ->
                val leg = old.leg
                val was = old.account as? FormAccount.Known
                val new = now[leg]?.account?.takeIf { it != was && it != FormAccount.Nobody }
                if (leg == null || was == null || new == null) return@firstNotNullOfOrNull null
                if (!shape.sourced(leg)) return@firstNotNullOfOrNull null
                val count = queries.totals(TransactionFilter(AccountKey.Linked(was.id))).count
                val statement =
                    shape
                        .supporting(leg)
                        .firstOrNull { it.own }
                        ?.let { said -> requireNotNull(shape.records[said.record]).source }
                when {
                    statement != null -> {
                        AccountScope(
                            was,
                            new,
                            count,
                            AccountScope.Statement(statement.id, statement.called()),
                        )
                    }

                    count > 1 && AccountKey.Linked(was.id) !in own -> {
                        AccountScope(was, new, count)
                    }

                    else -> {
                        null
                    }
                }
            }
        }

    /** Payments that the one being added may be: the same money on one of the same accounts, within a few days. */
    suspend fun alreadyThere(
        form: PaymentForm,
        today: LocalDate,
    ): List<AlreadyThere> =
        withContext(dispatcher) {
            val date = typedDate(form.date, today) ?: return@withContext emptyList()
            val asset = form.asset ?: return@withContext emptyList()
            val amount = (typedAmount(form.amount) as? TypedAmount.Amount)?.value ?: return@withContext emptyList()
            val accounts = listOfNotNull(form.from, form.to).filterIsInstance<FormAccount.Known>()
            if (accounts.isEmpty() || form.more) return@withContext emptyList()
            val filter =
                TransactionFilter(
                    from = date.minus(DatePeriod(days = SAME_DAYS)),
                    to = date.plus(DatePeriod(days = SAME_DAYS)),
                    asset = AssetKey.Linked(asset),
                    atLeast = amount,
                    atMost = amount,
                )
            queries
                .page(filter, MOST_SAME)
                .rows
                .filter { row ->
                    row.voidReason == null &&
                        row.legs.any { leg ->
                            val key = (leg.account.key as? AccountKey.Linked)?.id
                            accounts.any { it.id == key && it.name == leg.account.name }
                        }
                }.mapNotNull { row ->
                    val detail = details.transaction(row.id) ?: return@mapNotNull null
                    val who =
                        detail.records
                            .first()
                            .source
                            .called()
                    val payee =
                        row.legs
                            .firstOrNull { it.amount > BigDecimal.ZERO }
                            ?.account
                            ?.name ?: return@mapNotNull null
                    val symbol =
                        row.legs
                            .first()
                            .asset.symbol
                    AlreadyThere(row.id, "$who already lists ${said(amount, symbol)} to $payee on ${day(row.date)}")
                }
        }

    /** Saves what [form] changed of [open], if anything. [form] has no [problems]. */
    fun save(
        open: OpenForm,
        form: PaymentForm,
        today: LocalDate,
        everywhere: AccountScope? = null,
    ) {
        if (form == open.form && open.transaction != null) return
        saves.save(open.transaction ?: ADDING) {
            val id = open.transaction
            val request =
                withContext(dispatcher) {
                    if (id == null) {
                        newPayment(form, today, zone, stamp(), open.joins)
                    } else {
                        val detail = requireNotNull(details.transaction(id)) { "This payment is gone" }
                        FormChange(Shape(detail), open, form, today, zone, everywhere).request(stamp())
                    }
                }
            if (request == null) SaveOutcome.Saved() else outcome(request, setOfNotNull(id))
        }
    }

    /** Removes a payment that only a person typed. */
    fun remove(transaction: Long) =
        saves.save(transaction) {
            val request =
                withContext(dispatcher) {
                    val detail = requireNotNull(details.transaction(transaction)) { "This payment is gone" }
                    require(detail.typed.size == detail.records.size) { "What a source says can't be removed" }
                    ImportRequest(
                        time = stamp(),
                        sourceChanges = detail.typed.associate { requireNotNull(it.content.key) to SourceChange.REMOVE },
                    )
                }
            outcome(request, setOf(transaction))
        }

    /**
     * Saves [request] if only the transactions [ids], or the one being added where there are none, change with it.
     * Otherwise it asks first.
     */
    private suspend fun outcome(
        request: ImportRequest,
        ids: Set<Long>,
        tries: Int = 1,
    ): SaveOutcome<List<String>> =
        withContext(dispatcher) {
            val preview =
                if (ids.isNotEmpty()) ledger.applyUnlessMoreOnCopy(request, ids) else ledger.previewOnCopy(request)
            val report = preview.report
            val id = ids.firstOrNull()
            when {
                report.status == RequestStatus.SAVED -> {
                    saved(id)
                }

                report.status != RequestStatus.READY -> {
                    refused(report.problems)
                }

                id == null && report.transactionsChanged.isEmpty() && report.transactionsRemoved.isEmpty() -> {
                    val report = preview.confirm()
                    // Nobody is asked, so what was saved meanwhile only means working it out again.
                    if (report.status == RequestStatus.STALE && tries < NEW_PAYMENT_TRIES) {
                        outcome(request, ids, tries + 1)
                    } else {
                        finished(report, null)
                    }
                }

                else -> {
                    SaveOutcome.Asks(consequences(report)) { confirm(preview, id) }
                }
            }
        }

    private suspend fun confirm(
        preview: Change,
        id: Long?,
    ): SaveOutcome<List<String>> = withContext(dispatcher) { finished(preview.confirm(), id) }

    private suspend fun finished(
        report: ImportReport,
        id: Long?,
    ): SaveOutcome<List<String>> =
        if (report.status == RequestStatus.SAVED) {
            saved(id ?: report.transactionsMade.singleOrNull())
        } else {
            refused(report.problems.ifEmpty { listOf("Something was saved meanwhile. Try again") })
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
                detail.category,
                LocalDate.parse(detail.date),
                detail.refundOf?.let(linked::get)?.let { rowModel(it) },
                detail.refunds.mapNotNull(linked::get).map { rowModel(it) },
                mayRefund = row.changes.any { it.value > BigDecimal.ZERO } && !row.exchange && detail.refunds.isEmpty(),
                typed = detail.typed.isNotEmpty() && detail.typed.size == detail.records.size,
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
        outcome(request, setOf(transaction))
    }

    /**
     * The category that is suggested for all of [chosen]: what the last payments to those that most of them went to were
     * given. Null if nothing is known, or if they all have it.
     */
    suspend fun suggestedFor(chosen: Set<Long>): Long? =
        withContext(dispatcher) {
            val rows = queries.rowsOf(chosen.take(SUGGEST_FROM))
            val payees =
                rows
                    .mapNotNull { row ->
                        row.legs
                            .firstOrNull { it.amount > BigDecimal.ZERO }
                            ?.account
                            ?.key as? AccountKey.Linked
                    }.groupingBy { it.id }
                    .eachCount()
            val given =
                payees.entries
                    .sortedByDescending { it.value }
                    .take(MOST_PAYEES)
                    .mapNotNull { [account, count] -> details.lastCategory(account)?.id?.let { it to count } }
            val likeliest =
                given
                    .groupBy({ it.first }, { it.second })
                    .maxByOrNull { it.value.sum() }
                    ?.key
            likeliest?.takeIf { category -> rows.any { it.category?.id != category } }
        }

    /** Gives all of [chosen] a category, or none, as one change. */
    fun categoriseAll(
        chosen: Set<Long>,
        category: Long?,
    ) = actOnAll(chosen) { records -> listOf(RequestDecision.Categorise(records.values.flatten(), category)) }

    /** Gives all of [chosen] a detail, or changes it. */
    fun detailAll(
        chosen: Set<Long>,
        name: String,
        value: String,
    ) = actOnAll(chosen) { records -> listOf(RequestDecision.SetAttribute(records.values.flatten(), name.trim(), value.trim())) }

    /** None of [chosen] happened. */
    fun didNotHappenAll(
        chosen: Set<Long>,
        reason: String,
    ) = actOnAll(chosen) { records -> records.values.map { RequestDecision.Void(it.first(), reason.trim()) } }

    private fun actOnAll(
        chosen: Set<Long>,
        decisions: (Map<Long, List<Long>>) -> List<RequestDecision>,
    ) = saves.save(MANY) {
        val request =
            withContext(dispatcher) { ImportRequest(time = stamp(), decisions = decisions(queries.records(chosen))) }
        outcome(request, chosen)
    }
}
