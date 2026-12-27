package com.moneymanager.presenter.spending

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.setup.CategoryNode
import com.moneymanager.domain.model.setup.withAllIn
import com.moneymanager.importengineapi.CategoryChoice
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.undoRequest
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.query.CategoryFilter
import com.moneymanager.query.HistoryQueries
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SpendingQueries
import com.moneymanager.query.TransactionFilter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** The most columns a chart has. A narrow one draws fewer of them. */
const val COLUMNS = 12

/** Payments to give a category, and which one. */
data class Assignment(
    val records: List<Long>,
    val category: CategoryChoice,
)

/** The Spending place. It reads through `app/query` and hands the engine one request for each thing a person does. */
class SpendingPages(
    private val database: LedgerDatabase,
    private val today: () -> LocalDate,
    private val stamp: () -> ChangeStamp,
    queues: SaveQueues,
    private val dispatcher: CoroutineDispatcher = ioDispatcher,
) {
    private val queries = SpendingQueries(database)

    /** By what was saved, such as the name of who was paid. */
    val saves = queues.queue<String, Unit>()

    fun today(): LocalDate = today.invoke()

    suspend fun categories(): List<CategoryNode> =
        withContext(dispatcher) {
            database.repositories.categories
                .nodes()
                .sortedBy { it.name.lowercase() }
        }

    /** The month of the latest payment. */
    suspend fun start(): Period =
        withContext(dispatcher) {
            Period.month(queries.paymentDayNear(today()) ?: today())
        }

    suspend fun overview(
        period: Period,
        currency: AssetKey?,
        people: Set<Long>,
    ): SpendingOverview =
        withContext(dispatcher) {
            val columns = columnsOf(period, COLUMNS)
            val comparison = comparisonOf(period, today())
            val read = queries.periods(columns.map { it.span } + period.span + comparison.span, people)
            val now = read[columns.size]
            val before = read[columns.size + 1]
            val defaultCurrency = SetupQueries(database).defaults().currency
            val currencies = currenciesOf(listOf(now, before), defaultCurrency)
            val asset = currencies.firstOrNull { it.key == currency } ?: currencies.firstOrNull()
            val gaps = queries.gaps(period.span, people)
            val payments = now.lines.isNotEmpty() || now.pay.isNotEmpty()
            val nearest = if (payments) null else nearest(period)
            val categories = database.repositories.categories.nodes()
            val key = asset?.key
            SpendingOverview(
                period,
                currencies.map { it.choice() },
                asset?.choice(),
                key?.let { asset.written(now.cameIn(it)) },
                key?.let { asset.written(now.wentOut(it)) },
                key?.let { asset.written(now.cameIn(it) - now.wentOut(it)) },
                "than ${comparison.words}",
                comparison.soFar,
                asset?.let {
                    chartOf(columns, period, it, listOf("came in", "went out"), "Came in and went out") { index ->
                        listOf(read[index].cameIn(it.key), read[index].wentOut(it.key))
                    }
                },
                key?.let { Tree(categories, now.of(it), before.of(it), asset, Side.OUT).rows() }.orEmpty(),
                key?.let { Tree(categories, now.of(it), before.of(it), asset, Side.IN).rows() }.orEmpty(),
                key?.let { payRows(now.payOf(it), before.payOf(it)) }.orEmpty(),
                missingRows(gaps, period),
                leftOut(gaps),
                nothingAdded = !payments && nearest == null,
                nearest = nearest,
                noneCategorised = payments && now.lines.all { it.category == null },
            )
        }

    private suspend fun nearest(period: Period): Period? {
        val day = queries.paymentDayNear(period.span.to) ?: return null
        val kind = if (period.kind == PeriodKind.YEAR) Period.year(day.year) else Period.month(day)
        return kind.takeIf { it.span != period.span }
    }

    /** Null if [category] is gone. */
    suspend fun category(
        category: Long,
        period: Period,
        currency: AssetKey?,
        people: Set<Long>,
    ): CategoryModel? =
        withContext(dispatcher) {
            val categories = database.repositories.categories.nodes()
            val node = categories.firstOrNull { it.id == category } ?: return@withContext null
            val all = categories.withAllIn(category)
            val columns = columnsOf(period, COLUMNS)
            val comparison = comparisonOf(period, today())
            val read = queries.periods(columns.map { it.span } + period.span + comparison.span, people)
            val now = read[columns.size]
            val before = read[columns.size + 1]
            val defaultCurrency = SetupQueries(database).defaults().currency
            val inside = read.map { it.copy(lines = it.lines.filter { line -> line.category in all }, pay = emptyList()) }
            val currencies = currenciesOf(inside, defaultCurrency)
            val asset =
                currencies.firstOrNull { it.key == currency }
                    ?: currencies.firstOrNull()
                    ?: return@withContext empty(node, period, comparison)
            val key = asset.key
            // A category of money that only came in, such as interest, is said as that.
            val side = if (inside.all { sum -> sum.of(key).all { it.wentOut.isZero() && it.refunded.isZero() } }) Side.IN else Side.OUT
            val value = { index: Int -> inside[index].of(key).total(side.of) }
            val amount = value(columns.size)
            val earlier = (0 until columns.lastIndex).map(value).dropWhile { it.isZero() }
            val series = if (side == Side.OUT) "spent" else "came in"
            val paid = paidOf(category, period, asset, side, people)
            CategoryModel(
                node.name,
                period,
                comparison.soFar,
                asset.written(amount),
                asset.changeWords(amount, value(columns.size + 1), "than ${comparison.words}"),
                middle(earlier)?.let { asset.written(it) },
                chartOf(columns, period, asset, listOf(series), node.name) { listOf(value(it)) },
                Tree(categories, now.of(key), before.of(key), asset, side).smallerOf(category),
                paid.map { it.first },
                TransactionFilter(category = CategoryFilter.Of(category), from = period.span.from, to = period.span.to, people = people),
                paid.sumOf { it.second },
            )
        }

    private fun empty(
        node: CategoryNode,
        period: Period,
        comparison: Comparison,
    ) = CategoryModel(
        node.name,
        period,
        comparison.soFar,
        null,
        "Nothing in this period or in those before",
        null,
        null,
        emptyList(),
        emptyList(),
        TransactionFilter(category = CategoryFilter.Of(node.id), from = period.span.from, to = period.span.to),
        0,
    )

    /** Each row of who was paid, with how many payments it has. */
    private suspend fun paidOf(
        category: Long,
        period: Period,
        asset: AssetName,
        side: Side,
        people: Set<Long>,
    ): List<Pair<PaidRow, Int>> =
        queries
            .paid(CategoryFilter.Of(category), period.span, people)
            .filter { it.asset.key == asset.key }
            .filter { if (side == Side.OUT) !it.wentOut.isZero() || !it.refunded.isZero() else !it.cameIn.isZero() }
            .map { paid ->
                val refunded =
                    if (paid.refunded.isZero()) "" else ", after ${asset.written(paid.refunded, Signs.NONE).number} refunded"
                val count = if (paid.payments == 1) "1 payment" else "${paid.payments} payments"
                PaidRow(
                    paid.account.name,
                    count + refunded,
                    asset.written(if (side == Side.OUT) paid.wentOut else paid.cameIn),
                    TransactionFilter(
                        account = paid.account.key,
                        category = CategoryFilter.Of(category),
                        from = period.span.from,
                        to = period.span.to,
                        people = people,
                    ),
                ) to paid.payments
            }

    /** The payments without a category of [period], or of all time. */
    suspend fun uncategorised(
        period: Period?,
        people: Set<Long>,
    ): Uncategorised =
        withContext(dispatcher) {
            Uncategorised(queries.uncategorised(period?.span, people), SetupQueries(database).defaults().currency)
        }

    /** Gives each lot of payments its category, all in one change. [label] says what is saved. */
    fun give(
        label: String,
        assignments: List<Assignment>,
    ) {
        if (assignments.isEmpty()) return
        saves.save(label) {
            withContext(dispatcher) {
                val request =
                    ImportRequest(
                        time = stamp(),
                        decisions = assignments.map { RequestDecision.Categorise(it.records, it.category) },
                    )
                val report = database.applyRequest(request)
                if (report.status != RequestStatus.SAVED) {
                    return@withContext refused(report.problems)
                }
                val change = HistoryQueries(database).changes(1).firstOrNull()?.id
                SaveOutcome.Saved(change?.let { undoOf(it) })
            }
        }
    }

    private fun undoOf(change: Long): suspend () -> SaveOutcome<Unit> =
        {
            withContext(dispatcher) {
                val report = database.applyRequest(database.undoRequest(change, stamp()))
                if (report.status == RequestStatus.SAVED) SaveOutcome.Saved() else refused(report.problems)
            }
        }

    private fun refused(problems: List<String>) = SaveOutcome.Refused(problems.joinToString(" ").ifEmpty { "It could not be done" })
}
