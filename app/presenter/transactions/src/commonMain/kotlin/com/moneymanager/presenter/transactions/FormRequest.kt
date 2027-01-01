package com.moneymanager.presenter.transactions

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedPart
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.importengineapi.typedRecordId
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.parts.typedTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant

/** A changed account on a payment, whose old one is on other payments too: "Only this payment, or all of them". */
data class AccountScope(
    val old: FormAccount.Known,
    val new: FormAccount,
    /** How many transactions the old account has. */
    val count: Int,
    /** The source that lists the payment in the old account's own statement, if one does. */
    val statement: Statement? = null,
) {
    data class Statement(
        val source: Long,
        val name: String,
    )
}

private fun number(text: String): BigDecimal = (typedAmount(text, signed = true) as? TypedAmount.Amount)?.value ?: BigDecimal.ZERO

private fun answer(account: FormAccount): AnswerAccount =
    when (account) {
        is FormAccount.Known -> AnswerAccount.Known(account.id)
        is FormAccount.Typed -> AnswerAccount.New(account.name.trim())
        FormAccount.Nobody -> AnswerAccount.Unknown
    }

private fun FormLine.typedParts(side: Side): List<TypedPart> =
    parts.map {
        val amount = number(it.amount)
        TypedPart(it.description.trim(), if (side == Side.GAVE) -amount else amount)
    }

private fun FormLine.typed(
    side: Side,
    exchanged: Boolean,
    withParts: Boolean,
): TypedLine =
    TypedLine(
        answer(requireNotNull(account) { "Choose an account" }),
        requireNotNull(asset) { "Choose what it was in" },
        if (side == Side.GAVE) -number(amount) else number(amount),
        exchanged = exchanged,
        parts = if (withParts) typedParts(side) else emptyList(),
    )

/** A fee is taken from who paid it and put on their fee account, which the engine opens if there is none. */
private fun FormFee.typed(at: Int): List<TypedLine> {
    val asset = requireNotNull(asset)
    val amount = number(amount)
    val [payer, fees] =
        when (val account = account) {
            is FormAccount.Known -> AnswerAccount.Known(account.id) to AnswerAccount.Fees(account.id)
            is FormAccount.Typed -> AnswerAccount.New(account.name.trim()) to AnswerAccount.NewFees(account.name.trim())
            FormAccount.Nobody, null -> error("Choose the account that paid the fee")
        }
    return listOf(
        TypedLine(payer, asset, -amount),
        TypedLine(fees, asset, amount, feeOf = at),
    )
}

private fun typedLines(
    gave: List<FormLine>,
    received: List<FormLine>,
    fees: List<FormFee>,
    exchange: Boolean,
    withParts: Boolean,
): List<TypedLine> {
    val lines =
        gave.map { it.typed(Side.GAVE, exchange, withParts) } +
            received.map { it.typed(Side.RECEIVED, exchange, withParts) }
    return fees.fold(lines) { all, fee -> all + fee.typed(all.size) }
}

private fun PaymentForm.typedLines(withParts: Boolean): List<TypedLine> = typedLines(gave, received, fees, exchange, withParts)

private fun PaymentForm.attributes(): Map<String, String> =
    details.filter { it.name.isNotBlank() && it.value.isNotBlank() }.associate { it.name.trim() to it.value.trim() }

private fun PaymentForm.time(
    zone: TimeZone,
    today: LocalDate,
): EventTime = eventTime(date, time, zone, today)

private fun eventTime(
    date: String,
    time: String,
    zone: TimeZone,
    today: LocalDate,
): EventTime {
    val day = requireNotNull(typedDate(date, today)) { "This isn't a date" }
    val clock = time.takeIf { it.isNotBlank() }?.let(::typedTime) ?: return EventTime.DateOnly(day)
    return EventTime.Exact(day.atTime(clock).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE))
}

/** An amount, apart from how a person split it and when it was counted. */
private fun FormLine.plain() = copy(parts = emptyList(), date = null, time = "")

/** The amounts, their sides and what they were made of, apart from how a person split them. */
private fun PaymentForm.money() = Triple(gave.map { it.plain() }, received.map { it.plain() }, fees to exchange)

private fun PaymentForm.parts() = (gave + received).map { it.leg to it.parts }.filter { it.second.isNotEmpty() }

/** A source's own amount is believed over a typed one, so it is put right to what was typed. */
private fun PaymentForm.corrections(joins: Joins): RequestDecision? {
    val amounts =
        joins.own
            .mapNotNull { own ->
                val typed =
                    (if (own.paid) gave else received).singleOrNull {
                        (it.account as? FormAccount.Known)?.id == own.account && it.asset == own.asset
                    } ?: return@mapNotNull null
                own.line to if (own.paid) -number(typed.amount) else number(typed.amount)
            }.toMap()
    return if (amounts.isEmpty()) null else RequestDecision.CorrectAmounts(amounts)
}

/** The request that adds the payment [form] says. */
fun newPayment(
    form: PaymentForm,
    today: LocalDate,
    zone: TimeZone,
    stamp: ChangeStamp,
    joins: Joins? = null,
): ImportRequest {
    val record =
        TypedRecord(
            form.time(zone, today),
            form.description.trim(),
            form.typedLines(withParts = true),
            form.attributes(),
        )
    val category = form.category?.let { RequestDecision.Categorise(listOf(typedRecordId(0)), it) }
    val joined = joins?.let { RequestDecision.SameEvent(typedRecordId(0), it.record, true) }
    val corrected = joins?.let(form::corrections)
    return ImportRequest(time = stamp, typed = listOf(record), decisions = listOfNotNull(category, joined, corrected))
}

/** Every account [old] of the form is [new]. */
private fun PaymentForm.replacing(
    old: FormAccount,
    new: FormAccount,
): PaymentForm =
    copy(
        gave = gave.map { if (it.account == old) it.copy(account = new) else it },
        received = received.map { if (it.account == old) it.copy(account = new) else it },
        fees = fees.map { if (it.account == old) it.copy(account = new) else it },
    )

/** What the form is compared with: as it was opened, with what "Put back" already takes back. */
private fun OpenForm.baseline(form: PaymentForm): PaymentForm =
    corrections
        .filter { it.decisions.isNotEmpty() && form.putBack.containsAll(it.decisions) }
        .fold(this.form) { before, correction -> correction.putBack(before) }

/** Gathers one request out of what was changed. Null if nothing was. */
internal class FormChange(
    private val shape: Shape,
    open: OpenForm,
    typed: PaymentForm,
    private val today: LocalDate,
    private val zone: TimeZone,
    /** Set when every payment of the old account moves to the new one. */
    everywhere: AccountScope?,
) {
    private val decisions = mutableListOf<RequestDecision>()
    private val records = mutableListOf<TypedRecord>()
    private val removed = mutableMapOf<SourceKey, SourceChange>()
    private val edits = mutableListOf<Edit>()
    private val form: PaymentForm
    private val was: PaymentForm
    private val all = shape.detail.records.map { it.id }
    private val primary = (shape.saying.firstOrNull { it.id !in shape.typed } ?: shape.saying.first()).id

    init {
        var now = typed
        var before = open.baseline(typed)
        if (everywhere != null) {
            val target =
                when (val new = everywhere.new) {
                    is FormAccount.Typed -> {
                        edits += Edit.Rename(everywhere.old.id, new.name.trim())
                        everywhere.old.copy(name = new.name.trim())
                    }

                    is FormAccount.Known -> {
                        edits += Edit.Merge(everywhere.old.id, new.id)
                        new
                    }

                    FormAccount.Nobody -> {
                        error("An account can't become nobody")
                    }
                }
            now = now.replacing(everywhere.new, target)
            before = before.replacing(everywhere.old, target)
        }
        form = now
        was = before
    }

    fun request(stamp: ChangeStamp): ImportRequest? {
        val timeChanged = form.date != was.date || form.time != was.time
        val descriptionChanged = form.description != was.description
        if (shape.retyped != null) {
            retype(timeChanged, descriptionChanged)
        } else {
            if (was.dated) {
                redate()
            } else if (timeChanged) {
                val time = form.time(zone, today)
                val dating = (shape.detail.supporting.map { it.record } + all.take(1)).distinct()
                dating.forEach { decisions += RequestDecision.CorrectDate(it, time) }
            }
            if (descriptionChanged) decisions += RequestDecision.CorrectDescription(all.first(), form.description.trim())
            if (form.money() != was.money()) correct()
        }
        itemise()
        if (form.category != was.category) decisions += RequestDecision.Categorise(all, form.category)
        val before = was.attributes()
        val after = form.attributes()
        for (name in before.keys - after.keys) decisions += RequestDecision.RemoveAttribute(all, name)
        for ([name, value] in after) if (before[name] != value) decisions += RequestDecision.SetAttribute(all, name, value)
        decisions += form.putBack.map { RequestDecision.Withdraw(it) }
        if (listOf(decisions, records, edits).all { it.isEmpty() } && removed.isEmpty()) return null
        return ImportRequest(time = stamp, typed = records, decisions = decisions, sourceChanges = removed, edits = edits)
    }

    /**
     * Gives the amounts that a person dated their dates, on the records of the accounts' own statements. A record that
     * also names the other side would date that too, so then the other side keeps its own.
     */
    private fun redate() {
        val before = (was.gave + was.received).filter { it.leg != null }.associateBy { requireNotNull(it.leg) }
        val now = (form.gave + form.received).associateBy { it.leg }

        fun records(leg: Long): List<Long> {
            val said = shape.supporting(leg)
            return said
                .filter { it.own }
                .ifEmpty { said }
                .map { it.record }
                .distinct()
        }
        val changed =
            before.keys.filter { leg ->
                val new = now[leg] ?: return@filter false
                new.date != before.getValue(leg).date || new.time != before.getValue(leg).time
            }
        val reached = changed.flatMap(::records).toSet()
        val kept = before.keys.filter { leg -> shape.supporting(leg).any { it.record in reached } }
        for (leg in (changed + kept).distinct()) {
            val line = now[leg] ?: before.getValue(leg)
            val time = eventTime(line.date ?: form.date, line.time, zone, today)
            records(leg).forEach { decisions += RequestDecision.CorrectDate(it, time) }
        }
    }

    /** What only a person typed is typed again, so that nothing has to overrule it. */
    private fun retype(
        timeChanged: Boolean,
        descriptionChanged: Boolean,
    ) {
        val content = requireNotNull(shape.retyped).content
        val moneyChanged = form.money() != was.money()
        val partsHere = shape.itemisers.isEmpty()
        val partsChanged = partsHere && form.parts() != was.parts()
        val saidChanged = timeChanged || descriptionChanged
        if (!saidChanged && !moneyChanged && !partsChanged) return
        val lines =
            if (!moneyChanged && !partsChanged) {
                content.lines
            } else {
                form.typedLines(partsHere).map { line ->
                    val old = content.lines.firstOrNull { it.end() == line.end() }
                    line.copy(figures = old?.figures.orEmpty())
                }
            }
        records +=
            content.copy(
                time = if (timeChanged) form.time(zone, today) else content.time,
                description = form.description.trim(),
                lines = lines,
            )
    }

    /** Who, what and which way: what makes a line the one that was typed before. */
    private fun TypedLine.end() = Triple(account, asset, amount > BigDecimal.ZERO)

    /** The line that a correction of the amount [leg] is made on, the account's own first. */
    private fun line(leg: Long): Long =
        requireNotNull(shape.supporting(leg).firstOrNull { it.record !in shape.typed }) { "Nothing says this amount" }.line

    /** Corrects what a source says, and types what no source has. */
    private fun correct() {
        val amounts = mutableMapOf<Long, BigDecimal>()
        val before = (was.gave.map { Side.GAVE to it } + was.received.map { Side.RECEIVED to it }).filter { it.second.leg != null }
        val now = (form.gave + form.received).associateBy { it.leg }
        for ([side, old] in before) {
            val leg = requireNotNull(old.leg)
            if (!shape.sourced(leg)) continue
            val new = now[leg] ?: old.copy(amount = "0")
            if (new.account != old.account) {
                decisions += RequestDecision.CorrectAccount(line(leg), answer(requireNotNull(new.account)))
            }
            if (new.asset != old.asset) decisions += RequestDecision.CorrectAsset(line(leg), requireNotNull(new.asset))
            amounts.correctTotal(leg, side, new)
            if (form.exchange && !was.exchange) decisions += RequestDecision.Exchanged(line(leg))
        }
        for (old in was.fees.filter { it.leg?.let(shape::sourced) == true }) {
            val leg = requireNotNull(old.leg)
            val new = form.fees.firstOrNull { it.leg == leg } ?: continue
            if (new.amount != old.amount) amounts.correct(leg, number(new.amount))
        }
        if (amounts.isNotEmpty()) decisions += RequestDecision.CorrectAmounts(amounts)
        add()
    }

    /** What the amount [leg] has to be so that it holds what the form says and the fees that were paid from it. */
    private fun MutableMap<Long, BigDecimal>.correctTotal(
        leg: Long,
        side: Side,
        line: FormLine,
    ) {
        val fees =
            if (side == Side.RECEIVED) {
                BigDecimal.ZERO
            } else {
                form.fees
                    .filter { fee ->
                        val paidBy = fee.leg?.let(shape.fees::get)
                        paidBy == leg || (fee.leg == null && fee.account == line.account && fee.asset == line.asset)
                    }.fold(BigDecimal.ZERO) { total, fee -> total + number(fee.amount) }
            }
        val total = number(line.amount) + fees
        correct(leg, total)
    }

    private fun MutableMap<Long, BigDecimal>.correct(
        leg: Long,
        size: BigDecimal,
    ) {
        val was =
            requireNotNull(shape.legs[leg])
                .leg.amount
        if (was.abs().compareTo(size) == 0) return
        val total = if (was < BigDecimal.ZERO) -size else size
        val line = line(leg)
        val record = requireNotNull(shape.detail.supporting.first { it.line == line }).record
        val others =
            shape
                .supporting(leg)
                .filter { it.record == record && it.line != line }
                .fold(BigDecimal.ZERO) { sum, said -> sum + requireNotNull(shape.lines[said.line]).amount }
        this[line] = total - others
    }

    /** The amounts that no source has: one typed record holds them all. */
    private fun add() {
        fun typedOnly(leg: Long?) = leg == null || !shape.sourced(leg)

        // An amount that was worked out is added only once a person changes it.
        fun PaymentForm.addedLines(): Triple<List<FormLine>, List<FormLine>, List<FormFee>> {
            fun List<FormLine>.added(other: List<FormLine>) =
                filter { line ->
                    typedOnly(line.leg) &&
                        line.leg.let { leg ->
                            leg == null || shape.added(leg) || line.plain() != other.firstOrNull { it.leg == leg }?.plain()
                        }
                }.map { it.plain() }
            val before = was.gave + was.received
            return Triple(gave.added(before), received.added(before), fees.filter { typedOnly(it.leg) })
        }

        val [gave, received, fees] = form.addedLines()
        val [oldGave, oldReceived, oldFees] =
            Triple(
                was.gave.filter { it.leg?.let(shape::added) == true }.map { it.plain() },
                was.received.filter { it.leg?.let(shape::added) == true }.map { it.plain() },
                was.fees.filter { it.leg?.let(shape::added) == true },
            )
        val exchangeAdded = form.exchange != was.exchange && (oldGave + oldReceived).isNotEmpty()
        val same = listOf(gave, received, fees) == listOf(oldGave, oldReceived, oldFees)
        if (same && !exchangeAdded) return
        val mine =
            shape.detail.typed
                .filter { !it.content.onlyItemises }
                .map { it.content }
        val lines = typedLines(gave, received, fees, form.exchange, withParts = false)
        if (lines.isEmpty()) {
            mine.forEach { removed[requireNotNull(it.key)] = SourceChange.REMOVE }
            return
        }
        val kept = mine.firstOrNull()
        mine.drop(1).forEach { removed[requireNotNull(it.key)] = SourceChange.REMOVE }
        if (kept != null) {
            records += kept.copy(lines = lines)
        } else {
            join(TypedRecord(form.time(zone, today), "", lines))
        }
    }

    private fun join(record: TypedRecord) {
        records += record
        decisions += RequestDecision.SameEvent(typedRecordId(records.lastIndex), primary, true)
    }

    /** What the amounts were made of, when it isn't typed with the amounts themselves. */
    private fun itemise() {
        if (shape.retyped != null && shape.itemisers.isEmpty()) return
        if (form.parts() == was.parts()) return
        val lines =
            form.gave.filter { it.parts.isNotEmpty() }.map { it.typed(Side.GAVE, exchanged = false, withParts = true) } +
                form.received.filter { it.parts.isNotEmpty() }.map { it.typed(Side.RECEIVED, exchanged = false, withParts = true) }
        val mine = shape.itemisers.map { it.content }
        mine.drop(1).forEach { removed[requireNotNull(it.key)] = SourceChange.REMOVE }
        val kept = mine.firstOrNull()
        when {
            lines.isEmpty() -> kept?.let { removed[requireNotNull(it.key)] = SourceChange.REMOVE }
            kept != null -> records += kept.copy(lines = lines)
            else -> join(TypedRecord(form.time(zone, today), "", lines, onlyItemises = true))
        }
    }
}
