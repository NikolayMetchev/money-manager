package com.moneymanager.presenter.transactions

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.parts.timeText
import com.moneymanager.presenter.why.called
import com.moneymanager.query.Corrections
import com.moneymanager.query.LegDetail
import com.moneymanager.query.RecordDetail
import com.moneymanager.query.RecordLineDetail
import com.moneymanager.query.SupportingLine
import com.moneymanager.query.TransactionDetail
import com.moneymanager.query.feeLegs
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

private const val ISO_DATE_LENGTH = 10

/** Which field of the form something is about. */
sealed interface FieldAt {
    /** The form's date, or that of the amount [leg] where each has its own. */
    data class Date(
        val leg: Long? = null,
    ) : FieldAt

    data object Description : FieldAt

    data class Account(
        val leg: Long,
    ) : FieldAt

    data class Amount(
        val leg: Long,
    ) : FieldAt

    data class Asset(
        val leg: Long,
    ) : FieldAt
}

/** Under a field that a person changed: what the source says, which "Put back" returns to. */
data class Correction(
    val at: FieldAt,
    val says: String,
    val decisions: Set<Long>,
    private val back: (PaymentForm) -> PaymentForm,
) {
    /** [form] with the source's value again, to be saved with the rest of it. */
    fun putBack(form: PaymentForm): PaymentForm = back(form).copy(putBack = form.putBack + decisions)

    /** Whether [form] still has something to put back. */
    fun offeredOn(form: PaymentForm): Boolean = if (decisions.isEmpty()) putBack(form) != form else !form.putBack.containsAll(decisions)
}

/** A form as it was opened. */
data class OpenForm(
    /** Null to add one. */
    val transaction: Long?,
    val form: PaymentForm,
    val corrections: List<Correction> = emptyList(),
    /** The amounts that only a person typed, and can be taken away. */
    val added: Set<Long> = emptySet(),
    /** The name of who says each amount, or that a person added it. */
    val saidBy: Map<Long, String> = emptyMap(),
    /** The lines that support each amount, which tell it from the others after a save has worked the amounts out again. */
    val supporting: Map<Long, Set<Long>> = emptyMap(),
    /** The account and asset of each amount, for one that no line supports. */
    val ends: Map<Long, String> = emptyMap(),
    /** For one to add: what it is joined to, if a page offered it that way. */
    val joins: Joins? = null,
)

/** What a transaction is made of, as its form needs it. */
internal class Shape(
    val detail: TransactionDetail,
) {
    val legs: Map<Long, LegDetail> = detail.legs.associateBy { it.leg.id }
    val records: Map<Long, RecordDetail> = detail.records.associateBy { it.id }
    val lines: Map<Long, RecordLineDetail> = detail.records.flatMap { it.lines }.associateBy { it.id }

    /** The records that a person typed, by id. */
    val typed = detail.typed.associateBy { it.record }
    val itemisers = detail.typed.filter { it.content.onlyItemises }

    /** The records that say what happened: not the ones that only say what an amount was made of. */
    val saying = detail.records.filter { typed[it.id]?.content?.onlyItemises != true }

    /** Only a person typed it, in one record, which is changed by typing it again. */
    val retyped = saying.singleOrNull()?.let { typed[it.id] }

    private val supportingByLeg: Map<Long, List<SupportingLine>> = detail.supporting.groupBy { it.leg }

    fun supporting(leg: Long): List<SupportingLine> = supportingByLeg[leg].orEmpty()

    /** An amount that a source says, which can't be taken away. */
    fun sourced(leg: Long): Boolean = supporting(leg).any { it.record !in typed }

    /** An amount that only a person added. */
    fun added(leg: Long): Boolean = supporting(leg).let { said -> said.isNotEmpty() && said.all { it.record in typed } }

    /** The legs that are fees, each with the leg of the account that paid it. */
    val fees: Map<Long, Long> = detail.feeLegs()

    /** The fees that an amount that was given holds. */
    fun feesPaidBy(leg: Long): BigDecimal =
        fees
            .filterValues { it == leg }
            .keys
            .fold(BigDecimal.ZERO) { total, fee -> total + requireNotNull(legs[fee]).leg.amount }

    fun account(leg: LegDetail): FormAccount =
        when (val key = leg.leg.account.key) {
            is AccountKey.Linked -> {
                FormAccount.Known(key.id, leg.leg.account.name)
            }

            is AccountKey.Named -> {
                if (leg.leg.account.name == FormAccount.Nobody.name) FormAccount.Nobody else FormAccount.Typed(leg.leg.account.name)
            }

            is AccountKey.Comparison -> {
                FormAccount.Typed(leg.leg.account.name)
            }
        }

    fun asset(leg: LegDetail): Long? = (leg.leg.asset.key as? AssetKey.Linked)?.id
}

private fun BigDecimal.shown(): String = abs().toString()

/** The part's amount as it is read on the form: what was stored goes the way of its amount. */
private fun partShown(
    amount: BigDecimal,
    out: Boolean,
): String = (if (out) -amount else amount).toString()

/** The form of [detail]. [time] is when it happened, if that is known, and [symbols] the assets by their code. */
internal fun openForm(
    detail: TransactionDetail,
    time: LocalTime?,
    corrections: Corrections,
    symbols: Map<String, Long>,
    zone: TimeZone,
): OpenForm {
    val shape = Shape(detail)
    val gave = mutableListOf<FormLine>()
    val received = mutableListOf<FormLine>()
    val days =
        detail.legs
            .filter { it.leg.id !in shape.fees }
            .map { it.leg.date.take(ISO_DATE_LENGTH) }
            .distinct()
    val dated = days.size > 1
    val fees = mutableListOf<FormFee>()
    for (leg in detail.legs.sortedWith(compareBy<LegDetail> { it.leg.amount }.thenBy { it.leg.id })) {
        val id = leg.leg.id
        val paid = shape.fees[id]
        val out = leg.leg.amount < BigDecimal.ZERO
        val amount = leg.leg.amount.abs() - if (out) shape.feesPaidBy(id) else BigDecimal.ZERO
        if (paid != null) {
            val payer = requireNotNull(shape.legs[paid])
            fees += FormFee(shape.account(payer), leg.leg.amount.shown(), shape.asset(leg), id)
        } else if (amount > BigDecimal.ZERO) {
            // An amount that was only a fee is shown as the fee, and not again here.
            val parts = leg.parts.map { FormPart(it.description, partShown(it.amount, out)) }
            val line =
                FormLine(
                    shape.account(leg),
                    amount.toString(),
                    shape.asset(leg),
                    id,
                    parts,
                    leg.leg.date
                        .take(ISO_DATE_LENGTH)
                        .takeIf { dated },
                    leg.leg.time
                        ?.takeIf { dated }
                        ?.let { timeText(it.toLocalDateTime(zone).time) }
                        .orEmpty(),
                )
            if (out) gave += line else received += line
        }
    }
    val exchange = detail.exchanged.isNotEmpty()
    val two =
        !exchange && fees.isEmpty() && gave.size == 1 && received.size == 1 &&
            gave.single().asset == received.single().asset && gave.single().amount == received.single().amount
    val form =
        PaymentForm(
            date = detail.date.take(ISO_DATE_LENGTH),
            time = time?.let(::timeText).orEmpty(),
            description = detail.description,
            gave = gave,
            received = received,
            fees = fees,
            exchange = exchange,
            more = !two,
            category = detail.category?.id,
            details = detail.attributes.map { FormDetail(it.type, it.value) },
        )
    val saidBy =
        detail.legs.associate { leg ->
            val who =
                shape
                    .supporting(leg.leg.id)
                    .map { said -> requireNotNull(shape.records[said.record]).source }
                    .map { it.called() }
                    .distinct()
            leg.leg.id to if (shape.added(leg.leg.id)) "added by you" else who.joinToString(", ")
        }
    return OpenForm(
        detail.id,
        form,
        correctionsOf(shape, corrections, symbols, dated),
        detail.legs
            .map { it.leg.id }
            .filter(shape::added)
            .toSet(),
        saidBy,
        detail.legs.associate { leg -> leg.leg.id to shape.supporting(leg.leg.id).mapTo(mutableSetOf()) { it.line } },
        detail.legs.associate { leg ->
            leg.leg.id to "${leg.leg.account.name} ${leg.leg.asset.symbol} ${leg.leg.amount < BigDecimal.ZERO}"
        },
    )
}

private fun correctionsOf(
    shape: Shape,
    held: Corrections,
    symbols: Map<String, Long>,
    dated: Boolean,
): List<Correction> {
    val found = mutableListOf<Correction>()

    fun who(record: RecordDetail) = record.source.called()

    val redated = shape.detail.records.filter { it.id in held.dates && !dated }
    if (redated.isNotEmpty()) {
        val source = redated.first()
        found +=
            Correction(
                FieldAt.Date(),
                "${who(source)} says ${dayText(source.date)}",
                redated.flatMap { held.dates[it.id].orEmpty() }.toSet(),
            ) {
                it.copy(date = source.date.take(ISO_DATE_LENGTH), time = "")
            }
    }
    val described = shape.detail.records.filter { it.id in held.descriptions }
    if (described.isNotEmpty()) {
        val source = described.firstOrNull { it.description.isNotBlank() } ?: described.first()
        found +=
            Correction(
                FieldAt.Description,
                "${who(source)} says ${source.description.ifBlank { "nothing" }}",
                described.flatMap { held.descriptions[it.id].orEmpty() }.toSet(),
            ) { it.copy(description = source.description) }
    }
    for (leg in shape.detail.legs) {
        val id = leg.leg.id
        val said = shape.supporting(id).mapNotNull { shape.lines[it.line] }
        val out = leg.leg.amount < BigDecimal.ZERO

        fun correction(
            at: FieldAt,
            decided: Map<Long, List<Long>>,
            words: (RecordLineDetail) -> String,
            back: (PaymentForm, RecordLineDetail) -> PaymentForm,
        ) {
            val corrected = said.filter { it.id in decided }
            val line = corrected.firstOrNull() ?: return
            val record =
                requireNotNull(
                    shape.records[
                        shape.detail.supporting
                            .first { it.line == line.id }
                            .record,
                    ],
                )
            found +=
                Correction(at, "${who(record)} says ${words(line)}", corrected.flatMap { decided[it.id].orEmpty() }.toSet()) {
                    back(it, line)
                }
        }
        val own =
            shape
                .supporting(id)
                .filter { it.own }
                .ifEmpty { shape.supporting(id) }
                .map { it.record }
        // A save dates the other side too, to keep it, so only a date that differs from the source's is one that was changed.
        // It is put back by dating it as the source does: withdrawing would leave the other record to date it.
        own
            .firstOrNull { dated && it in held.dates }
            ?.let(shape.records::get)
            ?.takeIf { it.date.take(ISO_DATE_LENGTH) != leg.leg.date.take(ISO_DATE_LENGTH) }
            ?.let { record ->
                found +=
                    Correction(FieldAt.Date(id), "${who(record)} says ${dayText(record.date)}", emptySet()) { form ->
                        form.changingLine(id) { it.copy(date = record.date.take(ISO_DATE_LENGTH), time = "") }
                    }
            }
        correction(FieldAt.Amount(id), held.amounts, { it.amount.shown() }) { form, line ->
            val paid = if (out) shape.feesPaidBy(id) else BigDecimal.ZERO
            val amount = (line.amount.abs() - paid).toString()
            form.changingLine(id) { it.copy(amount = amount) }
        }
        correction(FieldAt.Account(id), held.accounts, { it.account }) { form, line ->
            form.changingLine(id) { it.copy(account = FormAccount.Typed(line.account)) }
        }
        correction(FieldAt.Asset(id), held.assets, { it.asset }) { form, line ->
            val asset = symbols[line.asset] ?: return@correction form
            form.changingLine(id) { it.copy(asset = asset) }
        }
    }
    return found
}

/** The line of the amount [leg] changed; in the form of two accounts one amount and one asset are both sides. */
private fun PaymentForm.changingLine(
    leg: Long,
    change: (FormLine) -> FormLine,
): PaymentForm {
    val at = (gave + received).firstOrNull { it.leg == leg } ?: return this
    val changed = change(at)
    val both = !more && (changed.amount != at.amount || changed.asset != at.asset)

    fun List<FormLine>.apply() =
        map {
            when {
                it.leg == leg -> changed
                both -> it.copy(amount = changed.amount, asset = changed.asset)
                else -> it
            }
        }
    return copy(gave = gave.apply(), received = received.apply())
}
