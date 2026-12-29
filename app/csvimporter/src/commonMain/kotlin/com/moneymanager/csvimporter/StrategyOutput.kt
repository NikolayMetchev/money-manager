package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EntityRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.ImportSubLine
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.OrderMeasure
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.OrderQuantity
import com.moneymanager.domain.model.OrderRecord
import com.moneymanager.domain.model.OrderSide
import com.moneymanager.domain.model.OrderState
import com.moneymanager.domain.model.Outcome
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.domain.model.Unread
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.observationmatcher.LEDGER_DECIMALS
import com.moneymanager.observationmatcher.fitsLedger
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.time.Instant

/** What a strategy made of some rows. */
class StrategyOutput(
    val records: List<ImportRecord>,
    val entities: List<EntityRecord>,
    val orders: List<OrderRecord>,
    /** Rows that couldn't be read, each with why. */
    val unread: List<Unread>,
    /** Rows a rule left out, by the reason it gave. */
    val skipped: Map<SourceRow, String>,
    /** What couldn't be read where there is no row to say it of: an item of an API's response. */
    val problems: List<String> = emptyList(),
    /** Which rule gave what, if the reading was asked for it. */
    val trace: Trace? = null,
)

/**
 * Runs [Strategy.rules] over [rows], then joins the rows that are one record. [chosen] is the account a person chose for the
 * file. With [traced] the output says which rule gave what. [onRow] is told how many rows are done before each next one, and
 * stops the reading by throwing.
 */
fun Strategy.read(
    rows: List<Row>,
    chosen: AccountRecord? = null,
    traced: Boolean = false,
    onRow: (Int) -> Unit = {},
): StrategyOutput {
    val compiled = Compiled()
    val rowTraces = mutableListOf<RowTrace>()
    val recordTraces = mutableListOf<RecordTrace>()
    val rowOfPiece = HashMap<Piece, Int>()
    val pieces =
        rows.mapIndexed { index, row ->
            onRow(index)
            val tracing = if (traced) RowTracing() else null
            runRules(rules, row, compiled, tracing).also { piece ->
                if (tracing != null) {
                    rowOfPiece[piece] = rowTraces.size
                    rowTraces += tracing.toTrace(row.rows, null)
                }
            }
        }
    val skipped = pieces.flatMap { piece -> piece.skipped?.let { reason -> piece.row.rows.map { it to reason } }.orEmpty() }.toMap()
    val kept = pieces.filter { it.skipped == null }
    val records = mutableListOf<ImportRecord>()
    val unread = mutableListOf<Unread>()
    val problems = mutableListOf<String>()

    fun refuse(
        group: List<Piece>,
        reason: String,
    ) {
        val sourceRows = group.flatMap { it.row.rows }
        if (sourceRows.isEmpty()) problems += reason
        sourceRows.forEach { unread += Unread(it, reason) }
    }
    val orders = mutableListOf<OrderRecord>()
    // Before the records: a row whose order can't be read is unread, so it can't be part of a record either.
    for (piece in kept) {
        val number = piece.order.number ?: continue
        try {
            orders += piece.order.record(number, piece.attributes)
        } catch (refusal: Refusal) {
            piece.problems += refusal.reason
        }
    }
    for (group in groups(kept)) {
        group.firstNotNullOfOrNull { it.problems.firstOrNull() }?.let {
            refuse(group, it)
            continue
        }
        when {
            group.any { it.saysRecord } -> {
                when (val result = Assembly(this, group, chosen).record()) {
                    is Assembled.Record -> {
                        records += result.record
                        if (traced) recordTraces += result.trace.copy(rows = group.map { rowOfPiece.getValue(it) })
                    }

                    is Assembled.Refused -> {
                        refuse(group, result.reason)
                    }
                }
            }

            group.none { it.entities.isNotEmpty() || it.order.anything } -> {
                refuse(group, "No rule gave it any lines")
            }
        }
    }
    val trace = if (traced) Trace(rowTraces, recordTraces) else null
    return StrategyOutput(records, kept.flatMap { it.entities }, orders, unread, skipped, problems, trace)
}

/** Rows with the same key are one record, in the order of their first row. Rows without a key are records of their own. */
private fun groups(pieces: List<Piece>): List<List<Piece>> {
    val groups = mutableListOf<MutableList<Piece>>()
    val open = HashMap<String, MutableList<MutableList<Piece>>>()
    for (piece in pieces) {
        val key = piece.key?.value
        if (key == null) {
            groups += mutableListOf(piece)
            continue
        }
        val candidates = open.getOrPut(key) { mutableListOf() }
        val within = piece.within
        val group =
            candidates.firstOrNull { group -> within == null || group.any { near(it, piece, within) } }
                ?: mutableListOf<Piece>().also {
                    candidates += it
                    groups += it
                }
        group += piece
    }
    return groups
}

private fun near(
    a: Piece,
    b: Piece,
    seconds: Int,
): Boolean {
    val first = a.time?.value?.instant() ?: return false
    val second = b.time?.value?.instant() ?: return false
    return (first - second).absoluteValue.inWholeSeconds <= seconds
}

private fun EventTime.instant(): Instant =
    when (this) {
        is EventTime.Exact -> instant
        is EventTime.DateOnly -> date.atStartOfDayIn(TimeZone.UTC)
    }

private sealed interface Assembled {
    data class Record(
        val record: ImportRecord,
        val trace: RecordTrace,
    ) : Assembled

    data class Refused(
        val reason: String,
    ) : Assembled
}

private class Refusal(
    val reason: String,
) : Exception(reason)

/** The ledger keeps no more decimals than that, and an amount is never rounded, so its row is one that couldn't be read. */
private fun checkPrecision(amount: BigDecimal) {
    if (!amount.fitsLedger()) throw Refusal("The amount $amount has more than $LEDGER_DECIMALS decimal places")
}

/** One record of rows that share a key. The first row to say something wins; lines, identifiers and gaps are all kept. */
private class Assembly(
    val strategy: Strategy,
    val group: List<Piece>,
    val chosen: AccountRecord?,
) {
    private class Named(
        val piece: Piece,
        val name: String,
        val build: LineBuild,
    ) {
        var amount: BigDecimal? = build.amount?.value

        // Where the amount was read: for a line that balances the others, where theirs were.
        var places = build.amount?.places.orEmpty()

        // The rows of the lines it took in: other rows' lines of the same coin of a trade.
        val rows = piece.row.rows.toMutableSet()
        val itemisation = mutableListOf<ImportSubLine>()

        // Once balanced, every line that is still counted has an amount.
        val known get() = checkNotNull(amount) { "$name has no amount" }

        /** A claim or a fee that leaves out its amount gets what makes its asset add up to zero. */
        val balances get() = !build.amountGiven && (standing == LineIs.CLAIMED || standing == LineIs.FEE)
        val stated get() = standing in setOf(LineIs.BALANCE, LineIs.WORTH, LineIs.TOTAL)
        lateinit var asset: AssetRecord
        lateinit var standing: LineIs
    }

    fun record(): Assembled =
        try {
            val record = build()
            Assembled.Record(record, checkNotNull(made))
        } catch (refusal: Refusal) {
            Assembled.Refused(refusal.reason)
        }

    private fun refuse(reason: String): Nothing = throw Refusal(reason)

    // What [build] made the record of, and which amounts it worked out from which lines.
    private var made: RecordTrace? = null
    private val workedOut = LinkedHashMap<String, List<String>>()

    private fun build(): ImportRecord {
        val time =
            group.firstNotNullOfOrNull { it.time }?.value
                ?: refuse(
                    group.firstNotNullOfOrNull { it.unreadTime }?.let { "\"$it\" fits none of the time's formats" } ?: "It has no time",
                )
        val voids = group.map { it.void }
        if (voids.any { it != null } && voids.any { it == null } && group.size > 1) {
            refuse("Some of its rows say it didn't happen, and others don't")
        }
        val gaps = group.flatMap { it.gaps }
        val named = group.flatMap { piece -> piece.lines.map { [name, build] -> Named(piece, name, build) } }
        named.forEach { line -> line.amount?.let(::checkPrecision) }
        val [parts, lines] = named.partition { it.build.partOf != null }
        for (line in lines) {
            line.standing = line.build.standing ?: refuse("The line \"${line.name}\" doesn't say what it is")
        }
        for (line in lines) line.asset = line.build.asset ?: defaultAsset(line, lines)
        val allBalances = group.firstNotNullOfOrNull { it.allBalances } ?: false
        if (allBalances && lines.any { it.standing == LineIs.BALANCE && it.amount == null }) {
            refuse("A complete list of balances has an unread amount")
        }
        val merged = mergeTradeLines(lines) + mergeClaimedLines(lines)
        // A stated figure of zero is still evidence; a movement of zero moves nothing.
        val counted =
            lines.filter {
                it !in merged &&
                    (
                        (it.stated && it.amount != null) ||
                            it.amount?.let { amount -> amount.signum() != 0 } ?: it.balances
                    )
            }
        balance(counted, gaps.isNotEmpty())
        val present = counted.filter { it.amount != null && (it.stated || it.known.signum() != 0) }
        if (present.none { it.standing == LineIs.OWN }) {
            val claims = present.filter { it.standing == LineIs.CLAIMED }
            if (claims.groupBy { it.asset.key() }.values.any { each ->
                    each.fold(BigDecimal.ZERO) { sum, line -> sum + line.known }.signum() != 0
                }
            ) {
                refuse("The document's claimed amounts do not add up")
            }
        }
        val ordered = order(present)
        val importLines =
            ordered.map { line ->
                ImportLine(
                    standing = standing(line),
                    account = account(line, ordered, merged),
                    asset = line.asset,
                    amount = line.known,
                    rows = line.rows,
                    places = line.places,
                    exchanged = line.build.exchanged == true,
                    subLines = line.itemisation + parts.filter { part -> parentOf(part, ordered) === line }.map { subLine(it, line) },
                    figures =
                        line.build.figures
                            .takeIf { line.itemisation.isEmpty() && line.standing != LineIs.TOTAL }
                            .orEmpty(),
                )
            }
        for (part in parts) {
            if (parentOf(part, ordered) ==
                null
            ) {
                refuse("""No line "${part.build.partOf}" for "${part.name}" to be part of""")
            }
        }
        made =
            RecordTrace(
                rows = emptyList(),
                lines = ordered.map { it.name },
                subLines =
                    ordered.map { line ->
                        List(line.itemisation.size) { line.name } + parts.filter { parentOf(it, ordered) === line }.map { it.name }
                    },
                workedOut = workedOut,
            )
        return ImportRecord(
            time = time,
            description =
                group
                    .firstNotNullOfOrNull { it.description }
                    ?.value
                    ?.trim()
                    .orEmpty(),
            identifiers = group.flatMapTo(LinkedHashSet()) { it.identifiers },
            outcome = voids.firstNotNullOfOrNull { it }?.let { Outcome.Declined(it) } ?: Outcome.Happened,
            attributes = group.fold(LinkedHashMap()) { all, piece -> all.apply { piece.attributes.forEach { [k, v] -> keepFirst(k, v) } } },
            lines = importLines,
            gaps = gaps,
            fillOf = group.firstNotNullOfOrNull { it.fillOf },
            refundOf = group.flatMapTo(LinkedHashSet()) { it.refundOf },
            allBalances = allBalances,
            payPeriod = group.firstNotNullOfOrNull { it.payPeriod },
        )
    }

    /**
     * A trade written a row for each fill, and for its fee, has a line for each coin and fill: the lines of one coin, from
     * different rows, add up into the first. Gives each line that was added to another, and the line it was added to.
     */
    private fun mergeTradeLines(lines: List<Named>): Map<Named, Named> {
        val merged = mutableMapOf<Named, Named>()
        val trade = lines.filter { it.standing == LineIs.OWN && it.build.exchanged == true && it.build.partOf == null && it.amount != null }
        for ([_, same] in trade.groupBy { it.build.account to it.asset.key() }) {
            val first = same.first()
            for (line in same.drop(1).filter { other -> other.piece !== first.piece }) {
                first.amount = first.known + line.known
                first.places = (first.places + line.places).distinct()
                first.rows += line.rows
                merged[line] = first
            }
        }
        return merged
    }

    /** A document with no own lines can itemise the claimed destination of its money over several rows. */
    private fun mergeClaimedLines(lines: List<Named>): Map<Named, Named> {
        if (lines.any { it.standing == LineIs.OWN }) return emptyMap()
        val merged = mutableMapOf<Named, Named>()
        val claims = lines.filter { it.standing == LineIs.CLAIMED && it.build.description != null && it.amount != null }
        for (same in claims
            .groupBy {
                Triple(
                    it.name,
                    (it.build.account as? LineAccountValue.Reported)?.record?.let { account ->
                        account.names.map { name -> name.value } to account.identifiers.map { identifier -> identifier.value }
                    },
                    it.asset.key(),
                )
            }.values) {
            val first = same.first()
            first.itemisation += same.map { ImportSubLine(checkNotNull(it.build.description).value, it.known, it.build.figures) }
            for (line in same.drop(1)) {
                first.amount = first.known + line.known
                first.places = (first.places + line.places).distinct()
                first.rows += line.rows
                merged[line] = first
            }
        }
        return merged
    }

    /** That of the row's first own line, else the record's. */
    private fun defaultAsset(
        line: Named,
        lines: List<Named>,
    ): AssetRecord {
        val own = lines.filter { it.standing == LineIs.OWN && it.build.asset != null }
        return (own.firstOrNull { it.piece === line.piece } ?: own.firstOrNull())?.build?.asset
            ?: refuse("The line \"${line.name}\" has no asset, and there is no own line to take it from")
    }

    /** A claim or a fee without an amount gets what makes its asset add up to zero. Not if there is a gap. */
    private fun balance(
        lines: List<Named>,
        gap: Boolean,
    ) {
        val open = lines.filter { it.amount == null }
        for ([_, missing] in open.groupBy { it.asset.key() }) {
            if (gap) {
                missing.forEach { it.amount = BigDecimal.ZERO }
                continue
            }
            if (missing.size >
                1
            ) {
                refuse("Only one line of each asset can leave out its amount: ${missing.joinToString { "\"${it.name}\"" }}")
            }
            val line = missing.single()
            val others =
                lines.filter {
                    it !== line && it.amount != null && it.asset.key() == line.asset.key() && it.build.exchanged != true &&
                        it.standing.counts()
                }
            line.amount = -others.fold(BigDecimal.ZERO) { sum, other -> sum + other.known }
            line.places = others.flatMap { it.places }.distinct()
            line.rows += others.flatMap { it.rows }
            workedOut[line.name] = others.map { it.name }
        }
    }

    /** Givers before receivers, unless the strategy gives an order. Stated figures last. */
    private fun order(lines: List<Named>): List<Named> {
        val order = strategy.order
        return lines.sortedWith(
            compareBy<Named> { if (it.standing.counts()) 0 else 1 }
                .thenBy { order.indexOf(it.name).let { index -> if (index < 0) order.size else index } }
                .thenBy { if (order.isEmpty() && it.known.signum() > 0) 1 else 0 },
        )
    }

    private fun standing(line: Named): Standing =
        when (line.standing) {
            LineIs.OWN -> {
                Standing.Own
            }

            LineIs.CLAIMED, LineIs.FEE -> {
                Standing.Claimed
            }

            LineIs.BALANCE -> {
                Standing.Stated(StatedFigure.Balance(line.build.at?.value))
            }

            LineIs.WORTH -> {
                Standing.Stated(StatedFigure.Worth(line.build.at?.value))
            }

            LineIs.TOTAL -> {
                val figure = line.build.figures.singleOrNull() ?: refuse("The total \"${line.name}\" doesn't say what it is one total of")
                val [from, to] = line.build.period ?: refuse("The total \"${line.name}\" has no period")
                Standing.Stated(StatedFigure.Total(figure, from, to))
            }
        }

    private fun account(
        line: Named,
        ordered: List<Named>,
        merged: Map<Named, Named>,
    ): LineAccount {
        if (line.standing == LineIs.FEE) {
            val target =
                line.build.feeOf?.let { name ->
                    find(name, line.piece, ordered + merged.keys)?.let { merged[it] ?: it }
                        ?: refuse("""No line "$name" for the fee "${line.name}"""")
                }
                    ?: ordered.firstOrNull { it.standing == LineIs.OWN }
                    ?: refuse("The fee \"${line.name}\" doesn't say whose it is")
            return LineAccount.FeeOf(ordered.indexOf(target))
        }
        val record =
            when (val account = line.build.account) {
                LineAccountValue.Chosen -> {
                    chosen ?: refuse(ACCOUNT_NOT_CHOSEN)
                }

                is LineAccountValue.Reported -> {
                    account.record
                }

                null -> {
                    if (line.standing ==
                        LineIs.CLAIMED
                    ) {
                        AccountRecord(emptyList(), emptyList())
                    } else {
                        refuse("The line \"${line.name}\" names no account")
                    }
                }
            }
        return LineAccount.Reported(record)
    }

    /** The line of that name in the same row, else the first in the record. */
    private fun find(
        name: String,
        piece: Piece,
        lines: List<Named>,
    ): Named? = lines.firstOrNull { it.name == name && it.piece === piece } ?: lines.firstOrNull { it.name == name }

    private fun parentOf(
        part: Named,
        lines: List<Named>,
    ): Named? = part.build.partOf?.let { find(it, part.piece, lines) }

    private fun subLine(
        part: Named,
        line: Named,
    ): ImportSubLine {
        val amount = part.amount?.abs() ?: refuse(""""${part.name}", part of "${line.name}", has no amount""")
        return ImportSubLine(
            description = part.build.description?.value ?: part.name,
            amount = if (line.known.signum() < 0) -amount else amount,
            figures = part.build.figures,
        )
    }
}

private fun LineIs.counts() = this == LineIs.OWN || this == LineIs.CLAIMED || this == LineIs.FEE

/** Two lines are of the same asset if the source says the same about it, wherever it said so. */
private fun AssetRecord.key() = names.map { it.value } to identifiers.map { it.value }

private fun BigDecimal.signum(): Int = compareTo(BigDecimal.ZERO)

private fun OrderBuild.record(
    number: OrderNumber,
    attributes: Map<String, String>,
): OrderRecord {
    fun missing(part: String): Nothing = throw Refusal("The order ${number.value} has no $part")
    val side =
        when (side?.lowercase()) {
            "buy" -> OrderSide.BUY
            "sell" -> OrderSide.SELL
            null -> missing("side")
            else -> throw Refusal("An order is bought or sold, not \"$side\"")
        }
    val state =
        when (state?.lowercase()) {
            "open" -> OrderState.OPEN
            "filled" -> OrderState.FILLED
            "partly filled" -> OrderState.PARTLY_FILLED
            "cancelled" -> OrderState.CANCELLED
            "rejected" -> OrderState.REJECTED
            null -> missing("state")
            else -> throw Refusal("An order is open, filled, partly filled, cancelled or rejected, not \"$state\"")
        }
    listOfNotNull(quantity, quantityAgainst, limit?.value).forEach(::checkPrecision)
    return OrderRecord(
        number = number,
        account = account ?: missing("account"),
        placedAt = placed ?: missing("time"),
        side = side,
        asset = asset ?: missing("asset"),
        against = against ?: missing("asset it is paid in"),
        state = state,
        quantity =
            quantity?.let { OrderQuantity(OrderMeasure.ASSET, it) }
                ?: quantityAgainst?.let { OrderQuantity(OrderMeasure.AGAINST, it) },
        limit = limit?.value?.takeIf { it.signum() != 0 },
        attributes = attributes,
        places = numberPlaces + limit?.places.orEmpty(),
    )
}
