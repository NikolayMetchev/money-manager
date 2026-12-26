package com.moneymanager.pages.strategy

import com.moneymanager.core.strategy.AccountPart
import com.moneymanager.core.strategy.AssetPart
import com.moneymanager.core.strategy.LineAccountPart
import com.moneymanager.core.strategy.LineIs
import com.moneymanager.core.strategy.LinePart
import com.moneymanager.core.strategy.RecordKey
import com.moneymanager.core.strategy.TextRow
import com.moneymanager.core.strategy.Then
import com.moneymanager.core.strategy.Value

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
}

/** Something that can be added to a rule's "Then". */
data class Addition(
    val label: String,
    val add: (Then) -> Then,
)

private val EMPTY = Value.Text("")

private val STANDINGS =
    mapOf(
        LineIs.OWN to "This account",
        LineIs.CLAIMED to "The other side",
        LineIs.FEE to "A fee",
        LineIs.BALANCE to "A balance",
        LineIs.WORTH to "What it is worth",
        LineIs.TOTAL to "A total",
    )

private val ROWS =
    mapOf(
        TextRow.NEW to "starts a row",
        TextRow.SAME to "continues the row above",
        TextRow.EVERY to "holds for every row",
        TextRow.DOCUMENT to "begins another document",
    )

/** What a rule says, part by part, in the order a person reads a record. */
fun Then.slots(): List<Slot> =
    buildList {
        capture?.let { text -> add(Slot.Plain("capture", "Capture", text) { copy(capture = it) }) }
        row?.let { current ->
            add(
                Slot.Choice("row", "The line", ROWS.values.toList(), ROWS[current]) { chosen ->
                    copy(row = ROWS.entries.firstOrNull { it.value == chosen }?.key)
                },
            )
        }
        skip?.let { value -> add(Slot.Values("skip", "Leave the row out, because", value) { copy(skip = it) }) }
        time?.let { value -> add(Slot.Values("time", "When it happened", value) { copy(time = it) }) }
        description?.let { value -> add(Slot.Values("description", "Description", value) { copy(description = it) }) }
        lines.forEach { [name, line] -> addAll(lineSlots(name, line)) }
        addAll(namedSlots("identifiers", "Its id", identifiers) { copy(identifiers = it) })
        addAll(namedSlots("refundOf", "Refunds the purchase with id", refundOf) { copy(refundOf = it) })
        addAll(namedSlots("fillOf", "Fills the order", fillOf) { copy(fillOf = it) })
        addAll(namedSlots("attributes", "A detail", attributes) { copy(attributes = it) })
        void?.let { value -> add(Slot.Values("void", "Didn't happen, because", value) { copy(void = it) }) }
        addAll(namedSlots("set", "Remember as", set) { copy(set = it) })
        record?.let { current ->
            add(
                Slot.Values("record", "Rows are one record if they share", current.key) { value ->
                    copy(record = value?.let { RecordKey(it, current.within) })
                },
            )
        }
    }

private fun Then.namedSlots(
    kind: String,
    label: String,
    values: Map<String, Value>,
    with: Then.(Map<String, Value>) -> Then,
): List<Slot> =
    values.map { [name, value] ->
        Slot.Named("$kind.$name", label, name, value) { newName, newValue ->
            // Two can't have one name: the other would be lost.
            if (newName != name && newName in values) return@Named this@namedSlots
            val changed =
                if (newValue == null) {
                    values - name
                } else {
                    // In the same place, so that renaming doesn't reorder a file that is written by hand.
                    values.entries.associate { [key, old] -> if (key == name) newName to newValue else key to old }
                }
            with(changed)
        }
    }

private fun Then.lineSlots(
    name: String,
    line: LinePart,
): List<Slot> {
    fun changed(part: LinePart?): Then = copy(lines = if (part == null) lines - name else lines + (name to part))
    val who = line.standing?.let { STANDINGS.getValue(it) } ?: "Line $name"
    val prefix = "lines.$name"
    val account = (line.account as? LineAccountPart.Described)?.account
    return buildList {
        add(
            Slot.Choice("$prefix.is", "Line $name is", STANDINGS.values.toList(), line.standing?.let { STANDINGS.getValue(it) }) { chosen ->
                changed(line.copy(standing = STANDINGS.entries.firstOrNull { it.value == chosen }?.key))
            },
        )
        line.amount?.let { value -> add(Slot.Values("$prefix.amount", "$who: amount", value) { changed(line.copy(amount = it)) }) }
        if (line.account == LineAccountPart.Chosen) {
            add(
                Slot.Choice("$prefix.account", "$who: account", listOf(CHOSEN_ACCOUNT), CHOSEN_ACCOUNT) {
                    changed(line.copy(account = if (it == null) null else LineAccountPart.Chosen))
                },
            )
        }
        if (account != null) {
            fun described(part: AccountPart) = changed(line.copy(account = LineAccountPart.Described(part)))
            account.name?.let { value ->
                add(Slot.Values("$prefix.account.name", "$who: name", value) { described(account.copy(name = it)) })
            }
            account.iban?.let { value ->
                add(Slot.Values("$prefix.account.iban", "$who: IBAN", value) { described(account.copy(iban = it)) })
            }
            account.cardLastFour?.let { value ->
                val label = "$who: last four of the card"
                add(Slot.Values("$prefix.account.card", label, value) { described(account.copy(cardLastFour = it)) })
            }
        }
        line.asset?.let { asset ->
            fun with(part: AssetPart) = changed(line.copy(asset = part.takeUnless { it == AssetPart() }))
            asset.currency?.let { value ->
                add(Slot.Values("$prefix.currency", "$who: currency", value) { with(asset.copy(currency = it)) })
            }
            asset.ticker?.let { value -> add(Slot.Values("$prefix.ticker", "$who: ticker", value) { with(asset.copy(ticker = it)) }) }
            asset.name?.let { value -> add(Slot.Values("$prefix.asset", "$who: asset", value) { with(asset.copy(name = it)) }) }
        }
        line.description?.let { value ->
            add(Slot.Values("$prefix.description", "$who: description", value) { changed(line.copy(description = it)) })
        }
        line.at?.let { value -> add(Slot.Values("$prefix.at", "$who: when it held", value) { changed(line.copy(at = it)) }) }
        line.feeOf?.let { text -> add(Slot.Plain("$prefix.feeOf", "$who: charged to line", text) { changed(line.copy(feeOf = it)) }) }
        line.partOf?.let { text -> add(Slot.Plain("$prefix.partOf", "$who: part of line", text) { changed(line.copy(partOf = it)) }) }
    }
}

private const val CHOSEN_ACCOUNT = "chosen when the file is added"

/** The parts that only "As text" changes, so that a rule's card still says that it has them. */
fun Then.otherParts(): List<String> =
    buildList {
        if (gaps.isNotEmpty()) add("Something is missing")
        if (allBalances != null) add("These balances are all that it holds")
        if (payPeriod != null) add("Pay period")
        if (account != null) add("An account by itself")
        if (person != null) add("A person by itself")
        if (order != null) add("An order")
        lines.forEach { [name, line] ->
            val described = (line.account as? LineAccountPart.Described)?.account
            val more =
                listOfNotNull(
                    "bank".takeIf { described?.bank != null },
                    "ids".takeIf { described != null && (described.ids.isNotEmpty() || described.sharedIds.isNotEmpty()) },
                    "owner".takeIf { described?.owner != null },
                    "money goes through it".takeIf { !described?.through.isNullOrEmpty() },
                    "asset ids".takeIf { line.asset?.let { asset -> asset.ids.isNotEmpty() || asset.sharedIds.isNotEmpty() } == true },
                    "exchanged".takeIf { line.exchanged != null },
                    "figure".takeIf { line.figures.isNotEmpty() },
                    "period".takeIf { line.period != null },
                )
            if (more.isNotEmpty()) add("Line $name: ${more.joinToString()}")
        }
    }

private fun unused(
    name: String,
    used: Set<String>,
): String = if (name !in used) name else (2..used.size + 2).map { "$name $it" }.first { it !in used }

private fun Then.withLine(
    name: String,
    line: LinePart,
): Then = copy(lines = lines + (unused(name, lines.keys) to line))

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
        if (textRule) {
            offer("Capture", capture != null) { it.copy(capture = "", row = it.row ?: TextRow.NEW) }
            offer("The line", row != null) { it.copy(row = TextRow.NEW) }
            add(Addition("Remember as") { it.copy(set = it.set + (unused("value", it.set.keys) to EMPTY)) })
            return@buildList
        }
        offer("Leave the row out", skip != null) { it.copy(skip = EMPTY) }
        offer("When it happened", time != null) { it.copy(time = Value.Time(EMPTY, listOf("dd/MM/yyyy"))) }
        offer("Description", description != null) { it.copy(description = EMPTY) }
        add(
            Addition("This account") {
                it.withLine("own", LinePart(LineIs.OWN, LineAccountPart.Chosen, amount = EMPTY, asset = AssetPart(currency = EMPTY)))
            },
        )
        add(
            Addition("The other side") {
                it.withLine("other", LinePart(LineIs.CLAIMED, LineAccountPart.Described(AccountPart(name = EMPTY))))
            },
        )
        add(Addition("A fee") { it.withLine("fee", LinePart(LineIs.FEE, amount = EMPTY, feeOf = "own")) })
        add(
            Addition("A balance") {
                it.withLine("balance", LinePart(LineIs.BALANCE, LineAccountPart.Chosen, amount = EMPTY))
            },
        )
        lines.forEach { [name, line] ->
            if (line.amount == null) add(Addition("Amount of line $name") { it.withPart(name) { part -> part.copy(amount = EMPTY) } })
            if (line.asset == null) {
                add(Addition("Currency of line $name") { it.withPart(name) { part -> part.copy(asset = AssetPart(currency = EMPTY)) } })
            }
            if (line.description == null) {
                add(Addition("Description of line $name") { it.withPart(name) { part -> part.copy(description = EMPTY) } })
            }
        }
        add(Addition("An id") { it.copy(identifiers = it.identifiers + (unused("id", it.identifiers.keys) to EMPTY)) })
        add(Addition("A detail") { it.copy(attributes = it.attributes + (unused("Detail", it.attributes.keys) to EMPTY)) })
        add(Addition("Remember as") { it.copy(set = it.set + (unused("value", it.set.keys) to EMPTY)) })
        offer("Didn't happen", void != null) { it.copy(void = EMPTY) }
        offer("Rows are one record", record != null) { it.copy(record = RecordKey(EMPTY)) }
    }

private fun Then.withPart(
    name: String,
    change: (LinePart) -> LinePart,
): Then = copy(lines = lines + (name to change(lines.getValue(name))))
