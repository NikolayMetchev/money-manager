package com.moneymanager.pages.why

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.engine.ChosenFact
import com.moneymanager.core.engine.Explanation
import com.moneymanager.core.engine.FactReason
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.Join
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.Rests
import com.moneymanager.core.engine.explainTransaction
import com.moneymanager.core.engine.undoRequest
import com.moneymanager.core.imports.Change
import com.moneymanager.core.imports.LeftOutOf
import com.moneymanager.core.imports.applyUnlessMoreOnCopy
import com.moneymanager.core.imports.leftOutOf
import com.moneymanager.core.imports.previewOnCopy
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.ChangeCause
import com.moneymanager.core.queries.Changed
import com.moneymanager.core.queries.DetailQueries
import com.moneymanager.core.queries.HistoryEntry
import com.moneymanager.core.queries.ItemAt
import com.moneymanager.core.queries.LineEvidence
import com.moneymanager.core.queries.PdfPlace
import com.moneymanager.core.queries.PdfQueries
import com.moneymanager.core.queries.RecordDetail
import com.moneymanager.core.queries.RowAt
import com.moneymanager.core.queries.RowPosition
import com.moneymanager.core.queries.SourceAct
import com.moneymanager.core.queries.SourceRowEntry
import com.moneymanager.core.queries.TransactionDetail
import com.moneymanager.core.queries.WholeVersion
import com.moneymanager.core.queries.WhyQueries
import com.moneymanager.core.strategy.StoredStrategy
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.pages.parts.MINUS
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.Preview
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import com.moneymanager.pages.parts.largest
import kotlinx.coroutines.withContext

/** Where one line says what it says. */
data class SourcePlace(
    val source: String,
    /** When the source was made. */
    val at: String,
    val sourceId: Long,
    /** The rows of a file that the line was read from, in order. */
    val rows: List<RowPosition>,
    /** The cells of those rows that were used, by row. */
    val used: Map<RowPosition, Set<Long>>,
    val items: List<ItemAt>,
    /** What was typed, if it was. */
    val typed: String,
    /** The strategy that read the source, where one did. */
    val strategy: String? = null,
    /** What the marked cells and fields were used for. */
    val usedFor: String = "this amount",
)

/** The pages of Why and History. They read through `core/queries`, and hand the engine one request for each action. */
class WhyPages(
    private val ledger: Ledger,
    private val stamp: () -> ChangeStamp,
) {
    private val database = ledger.database
    private val details = DetailQueries(database)
    private val queries = WhyQueries(database)
    private val pdfs = PdfQueries(database)
    private var reread: Pair<Pair<Long, String>, LeftOutOf?>? = null

    /** Null if the transaction is gone. */
    suspend fun transaction(id: Long): TransactionWhy? {
        val detail = details.transaction(id) ?: return null
        val explanation = database.explainTransaction(id) ?: return null
        // The line each record supports each amount with, to open the source at.
        val lines =
            detail.records
                .flatMap { record -> record.lines.mapNotNull { line -> line.leg?.let { (it to record.id) to line.id } } }
                .toMap()
        return whyModel(detail, explanation, lines)
    }

    suspend fun history(transaction: Long): History = History(queries.history(transaction).map(::historyLine))

    /** The place that [line], supporting the amount [leg], was read from. */
    suspend fun place(
        leg: Long?,
        line: Long,
    ): SourcePlace? {
        val evidence: LineEvidence =
            (if (leg == null) details.evidenceOfLine(line) else details.evidence(leg).firstOrNull { it.line == line }) ?: return null
        val used =
            evidence.rows.associate { row ->
                RowPosition(row.sheet, row.row) to
                    row.cells
                        .filter { it.marked }
                        .mapTo(mutableSetOf()) { it.column }
                        .toSet()
            }
        val items = queries.items(line)
        return SourcePlace(
            evidence.source.called(),
            moment(evidence.source.producedAt),
            evidence.source.id,
            used.keys.toList(),
            used,
            items,
            if (used.isEmpty() && items.isEmpty()) evidence.description else "",
            evidence.source.strategy,
        )
    }

    /** The History of an account, a person or an asset: every fact added or removed, newest first. */
    suspend fun entityHistory(entity: Long): History = History(entityHistoryLines(queries.entityHistory(entity)))

    /** Where the fact [fact] of an account, a person or an asset was read. Null if it is gone. */
    suspend fun factPlace(fact: Long): SourcePlace? {
        val place = queries.factPlace(fact) ?: return null
        return SourcePlace(
            place.source.called(),
            moment(place.source.producedAt),
            place.source.id,
            place.cells.keys.toList(),
            place.cells,
            place.items,
            "",
            place.source.strategy,
            usedFor = "this",
        )
    }

    suspend fun row(
        source: Long,
        at: RowPosition,
    ): RowAt? = queries.row(source, at)

    /** The rows before and after [at], to move among them. */
    suspend fun around(
        source: Long,
        at: RowPosition,
        before: Int,
        after: Int,
    ): List<SourceRowEntry> = queries.around(source, at, before, after)

    suspend fun item(
        request: Long,
        path: String,
        used: Set<String> = emptySet(),
    ): ItemAt? = queries.item(request, path, used)

    /** The page of a PDF that the row [at] was read from. Null if it wasn't read from one. */
    suspend fun pdf(
        source: Long,
        at: RowPosition,
        used: Set<Long>,
    ): PdfPlace? = pdfs.place(source, at.sheet, at.row, used)

    /** What a kept file is called. */
    suspend fun pdfName(source: Long): String =
        database.payPagesQueries
            .paySourceName(source)
            .awaitAsOneOrNull()
            ?.name
            .orEmpty()

    /** How many pages were read of a file, and the page at `index`, counted from 0, with its text. */
    suspend fun pdfPages(source: Long): Int = pdfs.pageCount(source)

    suspend fun pdfPageAt(
        source: Long,
        index: Int,
    ): PdfPlace? = pdfs.page(source, index)

    suspend fun pdfBytes(source: Long): ByteArray? = pdfs.bytes(source)

    /**
     * What the source's strategy leaves out of it, found by reading it again without saving. Reading a long file takes
     * a while, so the last source asked about is remembered while the strategies stay as they are.
     */
    suspend fun leftOut(source: Long): LeftOutOf? =
        withContext(ioDispatcher) {
            val strategies = StrategyFiles(database).stored().joinToString { (it as? StoredStrategy.Readable)?.file ?: it.name }
            val key = source to strategies
            reread?.takeIf { it.first == key }?.second
                ?: runCatchingCancellable { database.leftOutOf(source) }.getOrNull().also { reread = key to it }
        }

    /** What became of a payment that is gone. Null if it is still there, or never was. */
    suspend fun gone(transaction: Long): GoneWhy? {
        val gone = queries.gone(transaction) ?: return null
        return GoneWhy(
            gone.title.ifBlank { "A payment" },
            day(gone.date),
            historyLine(HistoryEntry(gone.change, false, emptyList(), null)),
            gone.replacedBy.map { it.transaction to "${day(it.date)}, ${it.description.ifBlank { "A payment" }}" },
            gone.waiting,
        )
    }

    /**
     * Does [action] for the page of [transaction], or of an account, a person or an asset, which has none. It is saved
     * if nothing else changes with it. Otherwise, and always for what takes a payment apart or a change back, nothing is
     * saved and the [Preview] says what would be.
     * A string is why it couldn't be done.
     */
    suspend fun ask(
        transaction: Long?,
        action: WhyAction,
    ): Outcome {
        // Working out what changes can take seconds, so it is never done on the thread that draws.
        return withContext(ioDispatcher) {
            val request =
                try {
                    request(action)
                } catch (refused: IllegalArgumentException) {
                    return@withContext Outcome.Refused(refused.message.orEmpty())
                }
            val change =
                when (action) {
                    is WhyAction.UseThis, is WhyAction.Withdraw -> ledger.applyUnlessMoreOnCopy(request, setOfNotNull(transaction))
                    is WhyAction.NotTheSame, is WhyAction.Undo -> ledger.previewOnCopy(request)
                }
            result(action, change)
        }
    }

    private fun result(
        action: WhyAction,
        change: Change,
    ): Outcome =
        when (change.report.status) {
            RequestStatus.SAVED -> {
                Outcome.Saved
            }

            RequestStatus.READY -> {
                Outcome.Ask(
                    Preview(title(action), consequences(change.report)) {
                        val report = withContext(ioDispatcher) { change.confirm() }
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
                    change.report.problems
                        .joinToString(" ")
                        .ifEmpty { "It could not be done" },
                )
            }
        }

    private suspend fun request(action: WhyAction): ImportRequest =
        when (action) {
            is WhyAction.UseThis -> {
                ImportRequest(time = stamp(), decisions = listOf(RequestDecision.Believe(action.record, action.fact)))
            }

            is WhyAction.NotTheSame -> {
                ImportRequest(
                    time = stamp(),
                    decisions =
                        action.these.flatMap { one -> action.others.map { RequestDecision.SameEvent(one, it, false) } },
                )
            }

            is WhyAction.Withdraw -> {
                ImportRequest(time = stamp(), decisions = listOf(RequestDecision.Withdraw(action.decision)))
            }

            is WhyAction.Undo -> {
                database.undoRequest(action.change, stamp())
            }
        }
}

private fun title(action: WhyAction): String =
    when (action) {
        is WhyAction.UseThis -> "Use this"
        is WhyAction.NotTheSame -> "Not the same payment"
        is WhyAction.Withdraw -> "Take it back"
        is WhyAction.Undo -> "Undo"
    }

/** What a change would do, in words. */
fun consequences(report: ImportReport): List<String> {
    fun count(
        number: Int,
        what: String,
    ): String? = if (number == 0) null else "$number ${if (number == 1) "payment" else "payments"} $what"
    val lines =
        listOfNotNull(
            count(report.transactionsMade.size, "will be added"),
            count(report.transactionsChanged.size, "will change"),
            count(report.transactionsRemoved.size, "will go"),
        ) +
            report.balanceChanges.map { "The balance of an account changes" }.distinct()
    return lines.ifEmpty { listOf("Nothing else changes") }
}

internal fun historyLine(entry: HistoryEntry): HistoryLine {
    val cause: ChangeCause = entry.cause
    val byPerson = cause.sources.isEmpty()
    val title =
        if (byPerson) {
            if (entry.copied.isNotEmpty()) {
                "You counted it"
            } else if (entry.made) {
                "You added it"
            } else {
                "You changed it"
            }
        } else {
            val first = cause.sources.first()
            val did =
                when (first.act) {
                    SourceAct.ADDED -> "was added"
                    SourceAct.REMOVED -> "was removed"
                    SourceAct.RESTORED -> "was brought back"
                    SourceAct.READ_AGAIN -> "was read again"
                    SourceAct.OTHER -> "changed"
                }
            val more = cause.sources.size - 1
            if (more == 0) "${first.name} $did" else "${first.name} and $more more $did"
        }
    val differences =
        entry.differences.map { difference ->
            val name =
                when (difference.what) {
                    Changed.DATE -> "Date"
                    Changed.DESCRIPTION -> "Description"
                    Changed.AMOUNT -> difference.account
                    Changed.HAPPENED -> "Didn't happen"
                    Changed.CATEGORY -> "Category"
                }
            val values =
                listOf(difference.before, difference.after).map { value ->
                    if (difference.what == Changed.DATE) day(value) else value.ifEmpty { "nothing" }
                }
            "$name  ${values[0]} → ${values[1]}"
        }
    val whyNot =
        when {
            cause.sources.any { it.act == SourceAct.READ_AGAIN } -> "Reading a file again can't be undone"
            else -> ""
        }
    return HistoryLine(
        cause.change,
        title,
        moment(cause.happenedAt),
        cause.device,
        differences.ifEmpty { if (entry.made) listOf("This payment was added") else emptyList() },
        if (whyNot.isEmpty()) WhyAction.Undo(cause.change) else null,
        whyNot,
        entry.whole?.let(::whole).orEmpty(),
        entry.copied.map { copied ->
            Copy(
                "Copied from ${copied.name.ifEmpty { "a file that has been erased" }}",
                copied.source,
                SourcePlaceRef(null, copied.line),
            )
        },
    )
}

private fun whole(version: WholeVersion): List<Pair<String, String>> =
    listOfNotNull(
        "Date" to day(version.date),
        "Description" to version.description,
        version.didNotHappen?.let { "Didn't happen" to it },
        ("Category" to version.category).takeIf { version.category.isNotEmpty() },
    ) + version.amounts.map { [account, amount] -> account to amount.replaceFirst('-', MINUS) } +
        version.records.map { [source, said] -> source to said }

private fun whyModel(
    detail: TransactionDetail,
    explanation: Explanation,
    lineOf: Map<Pair<Long, Long>, Long>,
): TransactionWhy {
    val records = detail.records.associateBy { it.id }
    val joins = explanation.joins.associateBy { it.record }

    fun part(
        name: String,
        value: String,
        fact: ChosenFact,
        reason: FactReason,
        leg: Long?,
        shown: (String) -> String,
    ): FactPart {
        val newer = explanation.newer.filter { it.fact == fact }.map { "A newer one says ${shown(it.value)}" }
        val used = reason.used?.let(records::get)
        val usedValue = reason.used?.let(reason.said::get)
        val others = reason.said.count { [id, said] -> id != reason.used && said == usedValue }
        val other = reason.said.entries.firstOrNull { shown(it.value) != value }
        val differing = other?.value?.let(shown)
        val older =
            used != null && other != null && records[other.key]?.source?.producedAt.orEmpty() < used.source.producedAt
        val supports = supports(records, joins, reason, fact, leg, lineOf, shown)
        return FactPart(
            name,
            value,
            restsSentence(reason, used?.source, others, differing, older),
            supports,
            newer,
            reason.decision?.let { WhyAction.Withdraw(it) },
        )
    }
    val sourceNames = detail.records.map { it.source.who() }.distinct()
    // What everything has in common is said once, at the top.
    val everything = sourceNames.singleOrNull()?.let { "According to $it" }

    fun FactPart.unlessCommon(): FactPart = if (rests == everything) copy(rests = "") else this
    val common =
        detail.records.maxByOrNull { it.source.producedAt }?.let { newest ->
            val more = sourceNames.size - 1
            "According to ${newest.source.who()}" +
                (if (more > 0) " and $more ${if (more == 1) "other" else "others"}" else "") +
                ", ${day(newest.source.producedAt)}."
        }
    val happened =
        explanation.happened
            .takeIf { detail.voidReason != null || it.decision != null }
            ?.let { part("Didn't happen", detail.voidReason.orEmpty(), ChosenFact.VOID, it, null) { said -> said } }
    val [exchange, price] = exchangeSentences(detail)
    val dated =
        detail.legs
            .map { it.leg.date.take(ISO_DATE_LENGTH) }
            .distinct()
            .size > 1
    return TransactionWhy(
        id = detail.id,
        title = detail.description.ifBlank { "A payment" },
        date = day(detail.date),
        common = common.orEmpty(),
        didNotHappen = detail.voidReason?.let { "Didn't happen: $it" }.orEmpty(),
        dateFact = part("Date", day(detail.date), ChosenFact.DATE, explanation.date, null, ::day).unlessCommon(),
        descriptionFact =
            part("Description", detail.description, ChosenFact.DESCRIPTION, explanation.description, null) { it }.unlessCommon(),
        happenedFact = happened,
        amounts =
            detail.legs.map { leg ->
                val amount = leg.leg.amount
                val symbol = leg.leg.asset.symbol
                val reason = explanation.amounts.getValue(leg.leg.id)
                val shown = { text: String -> figure(BigDecimal(text), symbol).toString() }
                AmountPartModel(
                    leg.leg.id,
                    leg.leg.account.name,
                    leg.leg.account.key,
                    figure(amount, symbol),
                    // A part is a share of the amount, so it has no direction of its own.
                    leg.parts.map { it.description to figure(it.amount.abs(), symbol, signs = Signs.NONE) },
                    part("Amount", figure(amount, symbol).toString(), ChosenFact.AMOUNT, reason, leg.leg.id, shown)
                        .let { fact -> fact.copy(rests = leg.workedOut ?: fact.unlessCommon().rests) },
                    if (dated) day(leg.leg.date) else "",
                )
            },
        exchange = exchange,
        price = price,
        largest = largest(detail.legs, { it.leg.asset.symbol }, { it.leg.amount }),
    )
}

/**
 * The records behind a fact. Those that say the same, from one institution and of one date, are one line. The one that
 * was used comes first, then those that differ, then those that agree.
 */
private fun supports(
    records: Map<Long, RecordDetail>,
    joins: Map<Long, Join>,
    reason: FactReason,
    fact: ChosenFact,
    leg: Long?,
    lineOf: Map<Pair<Long, Long>, Long>,
    shown: (String) -> String,
): List<Support> {
    val grouped =
        reason.said.keys
            .mapNotNull(records::get)
            .groupBy { Triple(it.source.who(), it.date, reason.said.getValue(it.id)) }
            .values
            .toList()
    val usedSays = reason.used?.let(reason.said::get)?.let(shown)
    val usedAt =
        reason.used
            ?.let(records::get)
            ?.source
            ?.producedAt
            .orEmpty()
    val ordered =
        grouped.sortedWith(
            compareByDescending<List<RecordDetail>> { group -> group.any { it.id == reason.used } }
                .thenByDescending { group -> shown(reason.said.getValue(group.first().id)) != usedSays },
        )
    return ordered.mapIndexed { index, group ->
        val first = group.firstOrNull { it.id == reason.used } ?: group.first()
        val says = shown(reason.said.getValue(first.id))
        val used = group.any { it.id == reason.used }
        val ids = group.map { it.id }
        val rest = reason.said.keys.filter { it !in ids && it in records }
        val note =
            when {
                used && reason.rests == Rests.NEWEST -> "Used: the newest"
                used && reason.rests == Rests.EARLIEST -> "Used: the earliest"
                used && reason.rests == Rests.CHOSEN -> "Used: you chose it"
                used -> "Used"
                says != usedSays && group.all { it.source.producedAt < usedAt } -> "Older"
                says != usedSays -> "Says something else"
                else -> "Says the same"
            }
        Support(
            listOf(first).plus(group - first).map {
                RecordLine(it.id, leg?.let { amountLeg -> lineOf[amountLeg to it.id] }, it.source.called(), says, it.description)
            },
            used,
            says,
            note,
            joinedSentenceOf(ids, ordered.take(index).flatMap { earlier -> earlier.map { it.id } }, joins.values),
            // Offered where the sources differ, and only for another than the one that is in use.
            WhyAction.UseThis(first.id, fact).takeIf { !used && says != usedSays },
            WhyAction.NotTheSame(ids, rest).takeIf {
                fact == ChosenFact.AMOUNT && index > 0 && rest.isNotEmpty() && first.lines.any { line -> line.standing == "OWN" }
            },
        )
    }
}

/** What joined one line of records to the lines above it, or nothing for the first line. */
private fun joinedSentenceOf(
    these: List<Long>,
    above: List<Long>,
    joins: Collection<Join>,
): String =
    joins
        .firstOrNull { (it.record in these && it.other in above) || (it.other in these && it.record in above) }
        ?.let(::joinedSentence)
        .orEmpty()
