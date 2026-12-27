package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EntityRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.Gap
import com.moneymanager.domain.model.GapKind
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.PayPeriod
import com.moneymanager.domain.model.PersonIdentifier
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.GapKindPart
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.OrderPart
import com.moneymanager.domain.model.rules.PayPeriodPart
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.monthsUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Instant

/** What the rules said about one row, each part filled in by the first rule that gave it something that isn't blank. */
internal class Piece(
    val row: Row,
) {
    var skipped: String? = null
    var time: Fact<EventTime>? = null

    /** A time that fits none of its formats, to say why the row has none. */
    var unreadTime: String? = null
    var description: Fact<String>? = null
    val identifiers = LinkedHashSet<TransactionIdentifier>()
    val refundOf = LinkedHashSet<TransactionIdentifier>()
    var fillOf: OrderNumber? = null
    val attributes = LinkedHashMap<String, String>()
    val lines = LinkedHashMap<String, LineBuild>()
    var void: String? = null
    val gaps = mutableListOf<Gap>()
    var allBalances: Boolean? = null
    var payPeriod: PayPeriod? = null
    val entities = mutableListOf<EntityRecord>()
    val order = OrderBuild()
    val sets = LinkedHashMap<String, Fact<String>>()
    var key: Fact<String>? = null
    var within: Int? = null

    /** Why a part could not be read, although the rule applied. */
    val problems = mutableListOf<String>()

    /** Whether it says anything that is part of a record, rather than an account, a person or an order alone. */
    val saysRecord get() = lines.isNotEmpty() || gaps.isNotEmpty() || void != null
}

internal class LineBuild {
    var standing: LineIs? = null
    var account: LineAccountValue? = null
    var asset: AssetRecord? = null
    var amount: Fact<BigDecimal>? = null

    /** A rule gave an amount, even if it read nothing: such a line isn't there rather than balancing the others. */
    var amountGiven = false
    var feeOf: String? = null
    var exchanged: Boolean? = null
    var partOf: String? = null
    var description: Fact<String>? = null
    var figures: List<LineFigure> = emptyList()
    var at: Fact<Instant>? = null
    var period: Pair<Instant, Instant>? = null
}

internal sealed interface LineAccountValue {
    data object Chosen : LineAccountValue

    data class Reported(
        val record: AccountRecord,
    ) : LineAccountValue
}

internal class OrderBuild {
    var number: OrderNumber? = null
    var numberPlaces: List<Place> = emptyList()
    var account: AccountRecord? = null
    var placed: Instant? = null
    var side: String? = null
    var asset: AssetRecord? = null
    var against: AssetRecord? = null
    var state: String? = null
    var quantity: BigDecimal? = null
    var quantityAgainst: BigDecimal? = null
    var limit: Fact<BigDecimal>? = null

    val anything get() = number != null
}

/** Runs [rules] over one row, top to bottom. The first to fill in a part wins, and a blank never fills anything in. */
internal fun runRules(
    rules: List<Rule>,
    row: Row,
    compiled: Compiled,
    tracing: RowTracing? = null,
): Piece {
    val piece = Piece(row)
    for ([index, rule] in rules.withIndex()) {
        val evaluation = Evaluation(row, piece.sets, compiled)
        if (!rule.conditions.all { evaluation.holds(it) }) continue
        tracing?.applied?.add(index)
        val then = rule.then
        then.skip?.let { skip ->
            piece.skipped = evaluation.text(skip)?.value ?: rule.name ?: "Left out"
            tracing?.skippedBy = index
            tracing?.sets = piece.sets
            return piece
        }
        for ([name, value] in then.set) {
            if (name !in piece.sets) {
                evaluation.text(value)?.let {
                    piece.sets[name] = it
                    tracing?.said("set.$name", index)
                }
            } else if (tracing != null && evaluation.text(value) != null) {
                tracing.said("set.$name", index)
            }
        }
        if (tracing != null) {
            // What this rule says by itself, whether or not an earlier one has said it.
            val own = Piece(row).also { Evaluation(row, piece.sets, compiled).fill(then, it) }
            own.parts().forEach { tracing.said(it, index) }
            repeat(own.entities.size) { tracing.entities += index }
        }
        // Later parts of the same rule see what it has set.
        Evaluation(row, piece.sets, compiled).fill(then, piece)
    }
    tracing?.sets = piece.sets
    return piece
}

private fun Evaluation.fill(
    then: Then,
    piece: Piece,
) {
    if (piece.time == null) {
        then.time?.let { value ->
            piece.time = time(value)
            if (piece.time == null && piece.unreadTime == null) piece.unreadTime = text(value)?.value
        }
    }
    if (piece.description == null) then.description?.let { piece.description = text(it) }
    piece.identifiers += identifiers(then.identifiers)
    piece.refundOf += identifiers(then.refundOf)
    if (piece.fillOf == null) piece.fillOf = identifiers(then.fillOf).firstOrNull()?.let { OrderNumber(it.type, it.value) }
    for ([name, value] in then.attributes) {
        if (name !in piece.attributes) text(value)?.let { piece.attributes[name] = it.value }
    }
    for ([name, part] in then.lines) fillLine(piece.lines.getOrPut(name) { LineBuild() }, part, piece)
    if (piece.void == null) then.void?.let { piece.void = text(it)?.value }
    piece.gaps += then.gaps.map { Gap(it.name, if (it.kind == GapKindPart.PART) GapKind.PART else GapKind.EVENT) }
    if (piece.allBalances == null) piece.allBalances = then.allBalances
    if (piece.payPeriod == null) then.payPeriod?.let { piece.payPeriod = payPeriod(it) }
    then.account?.let { account(it) }?.let { piece.entities += it }
    then.person?.let { person(it) }?.let { piece.entities += it }
    then.order?.let { fillOrder(piece.order, it, piece) }
    if (piece.key == null) {
        then.record?.let { record ->
            piece.key = text(record.key)
            piece.within = record.within
        }
    }
}

private fun Evaluation.payPeriod(part: PayPeriodPart): PayPeriod? {
    val payDay =
        when (val time = time(part.payDay)?.value) {
            is EventTime.DateOnly -> time.date
            is EventTime.Exact -> time.instant.toLocalDateTime(TimeZone.UTC).date
            null -> return null
        }
    val start =
        part.yearStart
            ?.let { text(it) }
            ?.value
            ?.trim() ?: "01-01"
    val sameYear = runCatching { LocalDate.parse("${payDay.year}-$start") }.getOrNull() ?: return null
    val yearStart = if (sameYear <= payDay) sameYear else sameYear.minus(1, DateTimeUnit.YEAR)

    fun number(
        value: Value?,
        last: Int,
    ): Int? =
        value
            ?.let { text(it) }
            ?.value
            ?.trim()
            ?.toIntOrNull()
            ?.takeIf { it in 1..last }

    fun month(count: Int): PayPeriod {
        val first = yearStart.plus(count - 1, DateTimeUnit.MONTH)
        return PayPeriod(first, first.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY), yearStart)
    }

    fun week(count: Int): PayPeriod {
        val first = yearStart.plus((count - 1) * DAYS, DateTimeUnit.DAY)
        return PayPeriod(first, first.plus(DAYS - 1, DateTimeUnit.DAY), yearStart)
    }

    number(part.month, MONTHS)?.let { return month(it) }
    number(part.week, WEEKS)?.let { return week(it) }
    number(part.number, WEEKS)?.let { count ->
        val months = yearStart.monthsUntil(payDay) + 1
        val weeks = yearStart.daysUntil(payDay) / DAYS + 1
        val fromMonth = abs(count - months)
        val fromWeek = abs(count - weeks)
        if (count <= MONTHS && fromMonth <= 1 && fromMonth <= fromWeek) return month(count)
        if (fromWeek <= 1) return week(count)
    }
    return PayPeriod(payDay, payDay, yearStart)
}

// A year numbers 12 months, and up to week 56 for a fortnightly or four-weekly payroll.
private const val MONTHS = 12
private const val WEEKS = 56
private const val DAYS = 7

private fun Evaluation.identifiers(parts: Map<String, Value>): List<TransactionIdentifier> =
    parts.mapNotNull { [type, value] -> text(value)?.let { TransactionIdentifier(type, it.value.trim()) } }

private fun Evaluation.fillLine(
    line: LineBuild,
    part: LinePart,
    piece: Piece,
) {
    if (line.standing == null) line.standing = part.standing
    if (line.account == null) {
        line.account =
            when (val account = part.account) {
                LineAccountPart.Chosen -> LineAccountValue.Chosen
                is LineAccountPart.Described -> account(account.account)?.let { LineAccountValue.Reported(it) }
                null -> null
            }
    }
    if (line.asset == null) line.asset = part.asset?.let { asset(it) }
    if (line.amount == null) {
        part.amount?.let { value ->
            line.amountGiven = true
            line.amount = amount(value)
            if (line.amount == null && text(value) != null) piece.problems += "\"${text(value)?.value}\" isn't an amount"
        }
    }
    if (line.feeOf == null) line.feeOf = part.feeOf
    if (line.exchanged == null) line.exchanged = part.exchanged
    if (line.partOf == null) line.partOf = part.partOf
    if (line.description == null) line.description = part.description?.let { text(it) }
    if (line.figures.isEmpty()) {
        line.figures =
            part.figures.mapNotNull { figure ->
                val subject = text(figure.subject) ?: return@mapNotNull null
                val name = text(figure.figure) ?: return@mapNotNull null
                LineFigure(subject.value, name.value)
            }
    }
    if (line.at == null) line.at = part.at?.let { instant(it) }
    if (line.period == null) {
        line.period =
            part.period?.let { period ->
                val from = instant(period.from)?.value ?: return@let null
                val to = instant(period.to)?.value ?: return@let null
                from to to
            }
    }
}

/** What [part] says about an account, or null if it says nothing. */
fun Evaluation.account(part: AccountPart): AccountRecord? {
    val identifiers = mutableListOf<Fact<AccountIdentifier>>()
    part.bank?.let { bank ->
        val country = text(bank.country)
        val number = text(bank.number)
        val code = bank.code?.let { text(it) }
        if (country != null && number != null && bank.code == null) {
            identifiers += Fact(AccountIdentifier.AccountNumber(country.value.trim(), number.value.trim()), country.places + number.places)
        } else if (country != null && number != null && code != null) {
            identifiers +=
                Fact(
                    AccountIdentifier.BankAccount(country.value.trim(), code.value.trim(), number.value.trim()),
                    country.places + code.places + number.places,
                )
        }
    }
    part.iban?.let { text(it) }?.let { identifiers += Fact(AccountIdentifier.Iban(it.value.trim()), it.places) }
    part.cardLastFour?.let { text(it) }?.let { identifiers += Fact(AccountIdentifier.CardLastFour(it.value.trim()), it.places) }
    for ([type, value] in part.ids) {
        text(value)?.let { identifiers += Fact(AccountIdentifier.Other(type, it.value.trim()), it.places) }
    }
    for ([type, value] in part.sharedIds) {
        text(value)?.let { identifiers += Fact(AccountIdentifier.Other(type, it.value.trim(), shareable = true), it.places) }
    }
    val names = listOfNotNull(part.name?.let { text(it) }?.let { Fact(it.value.trim(), it.places) })
    val owners = listOfNotNull(part.owner?.let { person(it) }?.let { Fact(it) })
    val through = part.through.map { Fact(it) }
    if (names.isEmpty() && identifiers.isEmpty() && owners.isEmpty()) return null
    return AccountRecord(names, identifiers, owners, through)
}

fun Evaluation.person(part: PersonPart): PersonRecord? {
    val names = listOfNotNull(part.name?.let { text(it) }?.let { Fact(it.value.trim(), it.places) })
    val identifiers = part.ids.mapNotNull { [type, value] -> text(value)?.let { Fact(PersonIdentifier(type, it.value.trim()), it.places) } }
    if (names.isEmpty() && identifiers.isEmpty()) return null
    return PersonRecord(names, identifiers)
}

fun Evaluation.asset(part: AssetPart): AssetRecord? {
    val identifiers = mutableListOf<Fact<AssetIdentifier>>()
    part.currency?.let { text(it) }?.let { identifiers += Fact(AssetIdentifier.CurrencyCode(it.value.trim()), it.places) }
    part.ticker?.let { text(it) }?.let { identifiers += Fact(AssetIdentifier.Ticker(it.value.trim()), it.places) }
    for ([type, value] in part.ids) {
        text(value)?.let { identifiers += Fact(AssetIdentifier.ProviderCode(type, it.value.trim()), it.places) }
    }
    for ([type, value] in part.sharedIds) {
        text(value)?.let { identifiers += Fact(AssetIdentifier.ProviderCode(type, it.value.trim(), shareable = true), it.places) }
    }
    val names = listOfNotNull(part.name?.let { text(it) }?.let { Fact(it.value.trim(), it.places) })
    if (names.isEmpty() && identifiers.isEmpty()) return null
    return AssetRecord(names, identifiers)
}

private fun Evaluation.fillOrder(
    order: OrderBuild,
    part: OrderPart,
    piece: Piece,
) {
    if (order.number == null) {
        part.number.entries.firstNotNullOfOrNull { [type, value] -> text(value)?.let { type to it } }?.let { [type, value] ->
            order.number = OrderNumber(type, value.value.trim())
            order.numberPlaces = value.places
        }
    }
    if (order.account == null) order.account = part.account?.let { account(it) }
    if (order.placed == null) order.placed = part.placed?.let { instant(it) }?.value
    if (order.side == null) {
        order.side =
            part.side
                ?.let { text(it) }
                ?.value
                ?.trim()
    }
    if (order.asset == null) order.asset = part.asset?.let { asset(it) }
    if (order.against == null) order.against = part.against?.let { asset(it) }
    if (order.state == null) {
        order.state =
            part.state
                ?.let { text(it) }
                ?.value
                ?.trim()
    }
    if (order.quantity == null) order.quantity = part.quantity?.let { amount(it) }?.value
    if (order.quantityAgainst == null) order.quantityAgainst = part.quantityAgainst?.let { amount(it) }?.value
    if (order.limit == null) order.limit = part.limit?.let { amount(it) }
    val placed = part.placed
    if (placed != null && order.placed == null && text(placed) != null) {
        piece.problems += "the order's time \"${text(placed)?.value}\" fits none of its formats"
    }
}
