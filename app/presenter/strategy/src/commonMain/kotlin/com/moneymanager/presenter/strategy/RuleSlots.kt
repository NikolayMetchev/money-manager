package com.moneymanager.presenter.strategy

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.GapKindPart
import com.moneymanager.domain.model.rules.GapPart
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.OrderPart
import com.moneymanager.domain.model.rules.PayPeriodPart
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value

/** What a value is read as, which says how it is shown and what it can be made of. */
enum class ValueKind {
    TEXT,

    /** An amount that a line moves: above zero is money in. */
    MOVED,

    /** Another amount: a balance, a quantity, a limit. */
    AMOUNT,
    TIME,
}

/**
 * One thing that a rule's "Then" says, with how to change it. A null takes it away again. [key] tells it from the rule's
 * other slots.
 */
sealed interface Slot {
    val key: String
    val label: String

    data class Values(
        override val key: String,
        override val label: String,
        val value: Value,
        val change: (Value?) -> Then,
        val kind: ValueKind = ValueKind.TEXT,
    ) : Slot

    /** A value under a name that the person can change, such as an id's type or a detail's name. */
    data class Named(
        override val key: String,
        override val label: String,
        val name: String,
        val value: Value,
        val change: (name: String, value: Value?) -> Then,
    ) : Slot

    data class Plain(
        override val key: String,
        override val label: String,
        val text: String,
        val change: (String?) -> Then,
    ) : Slot

    data class Choice(
        override val key: String,
        override val label: String,
        val options: List<String>,
        val chosen: String?,
        val change: (String?) -> Then,
    ) : Slot

    data class Flag(
        override val key: String,
        override val label: String,
        val ticked: Boolean,
        val change: (Boolean?) -> Then,
    ) : Slot
}

/** Something that can be added to a rule's "Then". */
data class Addition(
    val label: String,
    val add: (Then) -> Then,
)

/** Parts of a "Then" that belong together: a line, an order, an account or a person by itself. */
data class Block(
    val key: String,
    /** Null for what belongs to the record as a whole. */
    val title: String?,
    val slots: List<Slot>,
    /** What else it can hold. */
    val more: List<Addition> = emptyList(),
    /** The "Then" without it. */
    val removed: Then? = null,
    /** The name of the line that it is, if it is one. */
    val line: String? = null,
)

internal val EMPTY_VALUE: Value = Value.Text("")

private val TIME_VALUE: Value = Value.Time(EMPTY_VALUE, listOf("dd/MM/yyyy"))

private val ROWS =
    mapOf(
        TextRow.NEW to "starts a row",
        TextRow.SAME to "continues the row above",
        TextRow.EVERY to "holds for every row",
        TextRow.DOCUMENT to "begins another document",
    )

private val GAP_KINDS =
    mapOf(
        GapKindPart.PART to "part of the record",
        GapKindPart.EVENT to "a whole record",
    )

/** What a rule says, part by part, in the order a person reads a record. */
fun Then.blocks(): List<Block> =
    buildList {
        val record = recordSlots()
        if (record.isNotEmpty()) add(Block("record", null, record))
        lines.forEach { [name, line] -> add(lineBlock(name, line)) }
        payPeriod?.let { add(payPeriodBlock(it)) }
        account?.let { part ->
            fun change(changed: AccountPart?) = copy(account = changed)
            add(
                Block(
                    "account",
                    "An account by itself",
                    accountSlots("account", "Account", part, ::change),
                    accountAdditions(part, true, ::change),
                    removed = change(null),
                ),
            )
        }
        person?.let { part ->
            fun change(changed: PersonPart?) = copy(person = changed)
            add(
                Block(
                    "person",
                    "A person by itself",
                    personSlots("person", "Person", part, ::change),
                    personAdditions("Person", part, ::change),
                    removed = change(null),
                ),
            )
        }
        order?.let { add(orderBlock(it)) }
    }

/** Every slot of every block. */
fun Then.slots(): List<Slot> = blocks().flatMap { it.slots }

private fun Then.recordSlots(): List<Slot> =
    buildList {
        capture?.let { text -> add(Slot.Plain("capture", "Capture", text) { copy(capture = it) }) }
        row?.let { current ->
            add(
                Slot.Choice("row", "The line", ROWS.values.toList(), ROWS[current]) { chosen ->
                    copy(row = ROWS.entries.firstOrNull { it.value == chosen }?.key)
                },
            )
        }
        skip?.let { value -> add(Slot.Values("skip", "Leave the row out, because", value, { copy(skip = it) })) }
        time?.let { value -> add(Slot.Values("time", "When it happened", value, { copy(time = it) }, ValueKind.TIME)) }
        description?.let { value -> add(Slot.Values("description", "Description", value, { copy(description = it) })) }
        addAll(namedSlots("identifiers", "Its id", identifiers, { this@recordSlots }) { copy(identifiers = it) })
        addAll(namedSlots("refundOf", "Refunds the purchase with id", refundOf, { this@recordSlots }) { copy(refundOf = it) })
        addAll(namedSlots("fillOf", "Fills the order", fillOf, { this@recordSlots }) { copy(fillOf = it) })
        addAll(namedSlots("attributes", "A detail", attributes, { this@recordSlots }) { copy(attributes = it) })
        void?.let { value -> add(Slot.Values("void", "Didn't happen, because", value, { copy(void = it) })) }
        gaps.forEachIndexed { index, gap -> addAll(gapSlots(index, gap)) }
        allBalances?.let { ticked ->
            add(Slot.Flag("allBalances", "These balances are all that it holds", ticked) { copy(allBalances = it) })
        }
        addAll(namedSlots("set", "Remember as", set, { this@recordSlots }) { copy(set = it) })
        record?.let { current ->
            add(
                Slot.Values("record", "Rows are one record if they share", current.key, { value ->
                    copy(record = value?.let { RecordKey(it, current.within) })
                }),
            )
            add(
                Slot.Plain("record.within", "and are at most this many seconds apart", current.within?.toString().orEmpty()) { text ->
                    copy(record = RecordKey(current.key, text?.trim()?.toIntOrNull()))
                },
            )
        }
    }

private fun Then.gapSlots(
    index: Int,
    gap: GapPart,
): List<Slot> {
    fun changed(part: GapPart?) =
        copy(
            gaps =
                if (part ==
                    null
                ) {
                    gaps.filterIndexed { at, _ -> at != index }
                } else {
                    gaps.mapIndexed { at, old -> if (at == index) part else old }
                },
        )
    return listOf(
        Slot.Plain("gaps.$index.name", "Something is missing", gap.name) { changed(it?.let { name -> gap.copy(name = name) }) },
        Slot.Choice("gaps.$index.kind", "What is missing is", GAP_KINDS.values.toList(), GAP_KINDS.getValue(gap.kind)) { chosen ->
            changed(
                GAP_KINDS.entries
                    .firstOrNull { it.value == chosen }
                    ?.key
                    ?.let { gap.copy(kind = it) },
            )
        },
    )
}

/**
 * The values of [values], each under its name, which [with] puts in place of them. [unchanged] is what a new name that
 * another has already gives.
 */
internal fun namedSlots(
    prefix: String,
    label: String,
    values: Map<String, Value>,
    unchanged: () -> Then,
    with: (Map<String, Value>) -> Then,
): List<Slot> =
    values.map { [name, value] ->
        Slot.Named("$prefix.$name", label, name, value) { newName, newValue ->
            // Two can't have one name: the other would be lost.
            if (newName != name && newName in values) {
                unchanged()
            } else if (newValue == null) {
                with(values - name)
            } else {
                // In the same place, so that renaming doesn't reorder a file that is written by hand.
                with(values.entries.associate { [key, old] -> if (key == name) newName to newValue else key to old })
            }
        }
    }

internal fun unused(
    name: String,
    used: Set<String>,
): String = if (name !in used) name else (2..used.size + 2).map { "$name $it" }.first { it !in used }

/** What can still be added. A text rule captures and sets; the others fill in records. */
fun Then.additions(textRule: Boolean): List<Addition> =
    buildList {
        fun offer(
            label: String,
            there: Boolean,
            add: (Then) -> Then,
        ) {
            if (!there) add(Addition(label, add))
        }

        fun remember() = Addition("Remember as") { it.copy(set = it.set + (unused("value", it.set.keys) to EMPTY_VALUE)) }
        if (textRule) {
            offer("Capture", capture != null) { it.copy(capture = "", row = it.row ?: TextRow.NEW) }
            offer("The line", row != null) { it.copy(row = TextRow.NEW) }
            add(remember())
            return@buildList
        }
        offer("Leave the row out", skip != null) { it.copy(skip = EMPTY_VALUE) }
        offer("When it happened", time != null) { it.copy(time = TIME_VALUE) }
        offer("Description", description != null) { it.copy(description = EMPTY_VALUE) }
        addAll(lineAdditions())
        add(Addition("An id") { it.copy(identifiers = it.identifiers + (unused("id", it.identifiers.keys) to EMPTY_VALUE)) })
        add(Addition("A refund's purchase") { it.copy(refundOf = it.refundOf + (unused("id", it.refundOf.keys) to EMPTY_VALUE)) })
        offer("The order that it fills", fillOf.isNotEmpty()) { it.copy(fillOf = mapOf("order id" to EMPTY_VALUE)) }
        add(Addition("A detail") { it.copy(attributes = it.attributes + (unused("Detail", it.attributes.keys) to EMPTY_VALUE)) })
        add(remember())
        offer("Didn't happen", void != null) { it.copy(void = EMPTY_VALUE) }
        add(Addition("Something is missing") { it.copy(gaps = it.gaps + GapPart("fee", GapKindPart.PART)) })
        offer("These balances are all that it holds", allBalances != null) { it.copy(allBalances = true) }
        offer("The days that it pays for", payPeriod != null) { it.copy(payPeriod = PayPeriodPart(TIME_VALUE)) }
        offer("Rows are one record", record != null) { it.copy(record = RecordKey(EMPTY_VALUE)) }
        offer("An account by itself", account != null) { it.copy(account = AccountPart(name = EMPTY_VALUE)) }
        offer("A person by itself", person != null) { it.copy(person = PersonPart(name = EMPTY_VALUE)) }
        offer("An order", order != null) { it.copy(order = OrderPart(number = mapOf("order id" to EMPTY_VALUE))) }
    }

private fun lineAdditions(): List<Addition> {
    fun line(
        label: String,
        name: String,
        line: (Then) -> LinePart,
    ) = Addition(label) { it.copy(lines = it.lines + (unused(name, it.lines.keys) to line(it))) }
    return listOf(
        line("This account", "own") {
            LinePart(LineIs.OWN, LineAccountPart.Chosen, amount = EMPTY_VALUE, asset = AssetPart(currency = EMPTY_VALUE))
        },
        line("The other side", "other") {
            LinePart(LineIs.CLAIMED, LineAccountPart.Described(AccountPart(name = EMPTY_VALUE)))
        },
        line("A fee", "fee") { then ->
            val own =
                then.lines.entries
                    .firstOrNull { it.value.standing == LineIs.OWN }
                    ?.key
            LinePart(LineIs.FEE, amount = EMPTY_VALUE, feeOf = own ?: "own")
        },
        line("A balance", "balance") { LinePart(LineIs.BALANCE, LineAccountPart.Chosen, amount = EMPTY_VALUE) },
        line("What it is worth", "worth") { LinePart(LineIs.WORTH, LineAccountPart.Chosen, amount = EMPTY_VALUE) },
        line("A total", "total") { totalLine() },
    )
}

private fun Then.payPeriodBlock(period: PayPeriodPart): Block {
    fun changed(part: PayPeriodPart?) = copy(payPeriod = part)
    val optional =
        listOf<Triple<String, Pair<String, Value?>, (Value?) -> PayPeriodPart>>(
            Triple("yearStart", "Each year begins on" to period.yearStart) { period.copy(yearStart = it) },
            Triple("month", "Month of the year" to period.month) { period.copy(month = it) },
            Triple("week", "Week of the year" to period.week) { period.copy(week = it) },
            Triple("number", "Month or week of the year" to period.number) { period.copy(number = it) },
        )
    val slots =
        listOf(
            Slot
                .Values(
                    "payPeriod.payDay",
                    "Pay day",
                    period.payDay,
                    { changed(it?.let { day -> period.copy(payDay = day) }) },
                    ValueKind.TIME,
                ),
        ) +
            optional.mapNotNull { [key, said, with] ->
                said.second?.let { value -> Slot.Values("payPeriod.$key", said.first, value, { changed(with(it)) }) }
            }
    val more =
        optional.filter { it.second.second == null }.map { [_, said, with] -> Addition(said.first) { changed(with(EMPTY_VALUE)) } }
    return Block("payPeriod", "The days that it pays for", slots, more, removed = changed(null))
}
