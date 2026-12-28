package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.accountKey
import com.moneymanager.domain.model.accounts.assetKey
import com.moneymanager.observationmatcher.fromLedgerUnits
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

// The payslips and yearly documents of the database, read once and worked on in memory, as there are a few thousand at most.

/** An amount of a payslip that is a part of a line, or a line that has no parts. Signed as the ledger writes it. */
private class Item(
    val description: String,
    val amount: BigDecimal,
    val figures: List<String>,
    val account: AccountName,
    val leg: Long?,
    val line: Long,
    val asset: AssetName,
    /** A line without parts and without a figure: the net pay. */
    val bare: Boolean,
)

/** A total that a record states, signed as it is printed. */
internal class PrintedTotal(
    val figure: String,
    val from: LocalDate,
    val to: LocalDate,
    val amount: BigDecimal,
    val account: AccountName,
    val line: Long,
    val asset: AssetName,
) {
    val own: Boolean get() = from == to
}

internal class Payslip(
    val record: Long,
    val sourceId: Long,
    val subject: String,
    val date: LocalDate,
    val firstDate: LocalDate?,
    val yearStart: LocalDate?,
    val transaction: Long,
    val period: String,
    val taxCode: String?,
    val lines: List<PayLine>,
    val totals: List<PrintedTotal>,
    netLine: BigDecimal?,
    val asset: AssetName,
    var netPay: NetPay = NetPay.NotArrived,
) {
    val gross: BigDecimal? =
        lines
            .filter { it.kind == PayLineKind.EARNING || it.kind == PayLineKind.GIVEN_UP }
            .takeIf { it.isNotEmpty() }
            ?.addUp { it.amount }
    val deductions: BigDecimal = lines.filter { it.kind == PayLineKind.DEDUCTION }.addUp { it.amount }
    val net: BigDecimal? =
        netLine
            ?: gross?.let { pay ->
                pay - deductions + lines.filter { it.kind == PayLineKind.REFUND || it.kind == PayLineKind.NOT_PAY }.addUp { it.amount }
            }

    /** What this payslip adds to [figure]. */
    fun adds(figure: String): BigDecimal =
        lines
            .filter { figure in it.figures }
            .addUp {
                // What is given up takes from the gross pay, and adds to its own figure.
                val turned = it.kind == PayLineKind.REFUND || (it.kind == PayLineKind.GIVEN_UP && figure != PayFigures.GROSS)
                if (turned) -it.amount else it.amount
            }

    /** The total so far that it prints for [figure]. */
    fun printed(figure: String): BigDecimal? = totals.firstOrNull { !it.own && it.figure == figure }?.amount

    fun summary() = PayslipSummary(transaction, record, date, period, net, gross, asset, netPay)
}

/** A document for a whole year, such as a P60. */
internal class YearDocument(
    val record: Long,
    val sourceId: Long,
    /** Null for one that is in no transaction. */
    val transaction: Long?,
    val subject: String,
    val name: String,
    val date: LocalDate,
    val taxCode: String?,
    val totals: List<PrintedTotal>,
) {
    val yearStart: LocalDate get() = totals.minOfOrNull { it.from } ?: date.minus(DatePeriod(years = 1)).plus(1, DateTimeUnit.DAY)
}

internal class PayData(
    val payslips: List<Payslip>,
    val documents: List<YearDocument>,
    val unusable: List<UnusablePayslip>,
    val owners: Map<Long, Set<Long>>,
    val names: Map<Long, String>,
    val symbols: Map<Long, String>,
)

internal fun <T> Iterable<T>.addUp(amount: (T) -> BigDecimal): BigDecimal = fold(BigDecimal.ZERO) { sum, item -> sum + amount(item) }

/** The figures of an amount, with the one that it is shown and named by first. */
private fun inOrder(figures: List<String>): List<String> =
    figures.distinct().sortedWith(compareBy({ PayFigures.ORDER.indexOf(it).takeIf { at -> at >= 0 } ?: PayFigures.ORDER.size }, { it }))

/** "Acme Ltd #7" as its employer and employee number. */
internal fun jobParts(subject: String): Pair<String, String> = subject.substringBeforeLast(" #") to subject.substringAfterLast(" #", "")

internal suspend fun LedgerDatabase.loadPay(): PayData {
    val queries = read.payPagesQueries
    val symbols =
        read.queriesQueries
            .everyAsset()
            .awaitAsList()
            .associate { it.id to it.symbol }
    val names =
        read.queriesQueries
            .allAccountNames()
            .awaitAsList()
            .associate { it.id to it.name }

    fun account(
        id: Long?,
        text: String,
    ) = AccountName(accountKey(id, text), id?.let(names::get) ?: text)

    fun asset(
        id: Long?,
        text: String,
    ) = AssetName(assetKey(id, text), id?.let(symbols::get) ?: text)

    val records = queries.payRecords().awaitAsList()
    val ids = records.map { it.id }
    val lines = ids.chunked(IN_LIMIT).flatMap { queries.payLines(it).awaitAsList() }.groupBy { it.record_id }
    val parts = ids.chunked(IN_LIMIT).flatMap { queries.paySubLines(it).awaitAsList() }.groupBy { it.record_line_id }
    val attributes =
        ids
            .chunked(IN_LIMIT)
            .flatMap { queries.payAttributes(it).awaitAsList() }
            .groupBy { it.record_id }
            .mapValues { [_, rows] -> rows.associate { it.name to it.value_ } }
    val stated =
        read.reconciliationQueries
            .allStatedTotals()
            .awaitAsList()
            .groupBy { it.record_id }

    val payslips = mutableListOf<Payslip>()
    val documents = mutableListOf<YearDocument>()
    val unusable = mutableListOf<UnusablePayslip>()
    for (record in records) {
        val detail = attributes[record.id].orEmpty()
        val date = LocalDate.parse(record.event_date)
        val own = lines[record.id].orEmpty()
        val totals =
            stated[record.id].orEmpty().map { total ->
                val line = own.first { it.id == total.record_line_id }
                PrintedTotal(
                    total.figure,
                    Instant.fromEpochSeconds(total.from_timestamp).toLocalDateTime(TimeZone.UTC).date,
                    Instant.fromEpochSeconds(total.to_timestamp).toLocalDateTime(TimeZone.UTC).date,
                    // The ledger writes what leaves the employer as negative, and it is printed as pay.
                    BigDecimal(total.amount).let { if (PayFigures.leavesEmployer(total.figure)) -it else it },
                    account(line.account_id, line.account),
                    total.record_line_id,
                    asset(line.asset_id, line.asset),
                )
            }
        val subject = detail["Employment"] ?: stated[record.id]?.firstOrNull()?.subject
        val transaction = record.transaction_id
        val job = subject ?: (own.firstNotNullOfOrNull { it.subject } ?: parts.values.flatten().firstNotNullOfOrNull { it.subject })
        if (record.year_start == null) {
            if (subject != null) {
                val name = record.description.substringBefore(' ')
                documents += YearDocument(record.id, record.source_id, transaction, subject, name, date, detail["Tax code"], totals)
            }
        } else if (record.set_aside || transaction == null) {
            unusable += UnusablePayslip(record.source_id, record.description, date)
        } else if (job != null) {
            val items =
                own.filter { it.standing != "STATED" }.distinctBy { it.id }.flatMap { line ->
                    val account = account(line.account_id, line.account)
                    val asset = asset(line.asset_id, line.asset)
                    val split = parts[line.id]?.groupBy { it.id }?.values
                    split?.map { rows ->
                        val part = rows.first()
                        val figures = inOrder(rows.mapNotNull { it.figure })
                        Item(part.description, fromLedgerUnits(part.amount), figures, account, line.leg_id, line.id, asset, bare = false)
                    } ?: inOrder(own.filter { it.id == line.id }.mapNotNull { it.figure }).let { figures ->
                        listOf(
                            Item("", BigDecimal(line.amount), figures, account, line.leg_id, line.id, asset, bare = figures.isEmpty()),
                        )
                    }
                }
            val employer = employerOf(items, totals)
            val net = items.firstOrNull { it.bare && it.account.key != employer && it.amount > BigDecimal.ZERO }
            payslips +=
                Payslip(
                    record.id,
                    record.source_id,
                    job,
                    date,
                    record.first_date?.let(LocalDate::parse),
                    record.year_start?.let(LocalDate::parse),
                    transaction,
                    detail["Pay period"]?.replaceFirstChar { it.lowercase() }.orEmpty(),
                    detail["Tax code"],
                    payLines(items.filter { it !== net }, employer),
                    totals,
                    net?.amount,
                    net?.asset ?: items.firstOrNull()?.asset ?: totals.firstOrNull()?.asset ?: AssetName(AssetKey.Named(""), ""),
                )
        }
    }
    netPayOf(payslips, ::account)
    val owners =
        read.queriesQueries
            .everyOwner()
            .awaitAsList()
            .groupBy({ it.account_id }, { it.person_id })
            .mapValues { it.value.toSet() }
    return PayData(payslips.sortedWith(compareBy({ it.subject }, { it.date }, { it.record })), documents, unusable, owners, names, symbols)
}

/** Says of each payslip whether a statement says that its net pay arrived. */
private suspend fun LedgerDatabase.netPayOf(
    payslips: List<Payslip>,
    account: (Long?, String) -> AccountName,
) {
    val legs =
        payslips
            .asSequence()
            .map { it.transaction }
            .distinct()
            .chunked(IN_LIMIT)
            .toList()
            .flatMap { read.payPagesQueries.payTransactionLegs(it).awaitAsList() }
            .groupBy { it.transaction_id }
    for (payslip in payslips) {
        val net = payslip.net
        // A statement's own line stands for the net pay, and the payslip's claim of it then has no amount of its own.
        val leg =
            legs[payslip.transaction]
                .orEmpty()
                .firstOrNull { it.statement_record != 0L && net != null && BigDecimal(it.amount).compareTo(net) == 0 }
        if (leg != null) {
            val arrivedIn = account(leg.account_id, leg.account)
            val day = LocalDate.parse(leg.event_date)
            payslip.netPay = NetPay.Arrived(arrivedIn, day, leg.statement_record, payslip.transaction)
        }
    }
}

/** What each item of a payslip is, from its account and its figure. */
private fun payLines(
    items: List<Item>,
    employer: AccountKey?,
): List<PayLine> {
    // What the employer pays on top leaves the employer as well, under the same words.
    val onTop = items.filter { it.account.key == employer && it.figures.isEmpty() }.toMutableList()

    fun paidOnTop(item: Item): Boolean {
        val pair = onTop.firstOrNull { it.description == item.description && it.amount.compareTo(-item.amount) == 0 }
        return pair != null && onTop.remove(pair)
    }

    val others =
        items.filter { it.account.key != employer }.map { item ->
            when {
                PayFigures.GROSS in item.figures -> {
                    item.line(PayLineKind.GIVEN_UP, -item.amount)
                }

                paidOnTop(item) || item.figures.any { it.startsWith(PayFigures.EMPLOYER_PREFIX) } -> {
                    item.line(PayLineKind.ON_TOP, item.amount)
                }

                item.amount < BigDecimal.ZERO -> {
                    item.line(PayLineKind.REFUND, -item.amount)
                }

                else -> {
                    item.line(PayLineKind.DEDUCTION, item.amount)
                }
            }
        }
    val given =
        items.filter { it.account.key == employer }.mapNotNull { item ->
            when {
                PayFigures.GROSS in item.figures -> item.line(PayLineKind.EARNING, -item.amount)
                item in onTop -> item.line(PayLineKind.NOT_PAY, -item.amount)
                else -> null
            }
        }
    return given + others
}

private fun Item.line(
    kind: PayLineKind,
    shown: BigDecimal,
) = PayLine(kind, description, shown, account, figures, leg, line)

/** Where the pay comes from. */
private fun employerOf(
    items: List<Item>,
    totals: List<PrintedTotal>,
): AccountKey? =
    items.firstOrNull { PayFigures.GROSS in it.figures && it.amount < BigDecimal.ZERO }?.account?.key
        ?: totals.firstOrNull { it.figure == PayFigures.GROSS }?.account?.key
        ?: items
            .filter { !it.bare }
            .minByOrNull { it.amount }
            ?.account
            ?.key
