package com.moneymanager.presenter.transactions

import com.moneymanager.presenter.parts.dayText

/** A form after its payment changed: as it is opened now, with what was typed, and what is different of the payment. */
data class Carried(
    val open: OpenForm,
    val form: PaymentForm,
    val says: List<String>,
)

/**
 * [typed] on [now], the same payment as it is opened now. What the person changed of [was] stays as typed, and every
 * other field takes what it is now. A save works the amounts out again under new numbers, so they are told apart by
 * the lines that support them.
 */
fun carried(
    was: OpenForm,
    typed: PaymentForm,
    now: OpenForm,
    choices: Choices,
): Carried {
    val renamed = renamedLegs(was, now)
    val before = was.form.renamed(renamed)
    val mine = typed.renamed(renamed)
    return Carried(now, merged(before, mine, now), differences(before, now.form, choices))
}

/** By the number that an amount had, the number it has now. */
private fun renamedLegs(
    was: OpenForm,
    now: OpenForm,
): Map<Long, Long> {
    val found = mutableMapOf<Long, Long>()
    val free = (now.supporting.keys + now.ends.keys).toMutableSet()

    fun take(
        leg: Long,
        new: Long?,
    ) {
        if (new != null && free.remove(new)) found[leg] = new
    }
    for ([leg, lines] in was.supporting) {
        take(leg, free.maxByOrNull { now.supporting[it].orEmpty().count(lines::contains) }?.takeIf { sharesLine(now, it, lines) })
    }
    for ([leg, end] in was.ends) {
        if (leg !in found) take(leg, free.firstOrNull { now.ends[it] == end })
    }
    return found
}

private fun sharesLine(
    now: OpenForm,
    leg: Long,
    lines: Set<Long>,
): Boolean = now.supporting[leg].orEmpty().any(lines::contains)

private fun PaymentForm.renamed(names: Map<Long, Long>): PaymentForm =
    copy(
        gave = gave.map { line -> line.copy(leg = line.leg?.let { names[it] ?: it }) },
        received = received.map { line -> line.copy(leg = line.leg?.let { names[it] ?: it }) },
        fees = fees.map { fee -> fee.copy(leg = fee.leg?.let { names[it] ?: it }) },
    )

private fun <T> pick(
    before: T,
    mine: T,
    now: T,
): T = if (mine == before) now else mine

private fun merged(
    before: PaymentForm,
    mine: PaymentForm,
    open: OpenForm,
): PaymentForm {
    val now = open.form
    val untouched = mine.gave == before.gave && mine.received == before.received && mine.fees == before.fees

    fun side(side: Side) =
        mergedAmounts(before.lines(side), mine.lines(side), now.lines(side), { it.leg }, { it.copy(leg = null) }) { old, typed, new ->
            new.copy(
                account = pick(old.account, typed.account, new.account),
                amount = pick(old.amount, typed.amount, new.amount),
                asset = pick(old.asset, typed.asset, new.asset),
                parts = pick(old.parts, typed.parts, new.parts),
                date = pick(old.date, typed.date, new.date),
                time = pick(old.time, typed.time, new.time),
            )
        }
    val inForce = open.corrections.flatMapTo(mutableSetOf()) { it.decisions }
    return PaymentForm(
        date = pick(before.date, mine.date, now.date),
        time = pick(before.time, mine.time, now.time),
        description = pick(before.description, mine.description, now.description),
        gave = if (untouched) now.gave else side(Side.GAVE),
        received = if (untouched) now.received else side(Side.RECEIVED),
        fees =
            if (untouched) {
                now.fees
            } else {
                mergedAmounts(before.fees, mine.fees, now.fees, { it.leg }, { it.copy(leg = null) }) { old, typed, new ->
                    new.copy(
                        account = pick(old.account, typed.account, new.account),
                        amount = pick(old.amount, typed.amount, new.amount),
                        asset = pick(old.asset, typed.asset, new.asset),
                    )
                }
            },
        exchange = pick(before.exchange, mine.exchange, now.exchange),
        more = mine.more || now.more,
        category = pick(before.category, mine.category, now.category),
        details = pick(before.details, mine.details, now.details),
        // What was to be put back, and has been since, needs no putting back.
        putBack = mine.putBack.intersect(inForce),
    )
}

/**
 * The amounts of a side: those there are now, each with what was typed of it, those that were added, and those that are
 * gone but were typed in, which are added again. What was taken away stays away.
 */
private fun <T> mergedAmounts(
    before: List<T>,
    mine: List<T>,
    now: List<T>,
    leg: (T) -> Long?,
    asAdded: (T) -> T,
    merge: (T, T, T) -> T,
): List<T> {
    fun List<T>.of(id: Long?) = firstOrNull { leg(it) == id }
    val there =
        now.mapNotNull { new ->
            val old = before.of(leg(new)) ?: return@mapNotNull new
            mine.of(leg(new))?.let { merge(old, it, new) }
        }
    val gone = mine.filter { typed -> leg(typed) != null && now.of(leg(typed)) == null && before.of(leg(typed)) != typed }
    return there + mine.filter { leg(it) == null } + gone.map(asAdded)
}

/** What is different of a payment, as sentences. */
private fun differences(
    before: PaymentForm,
    now: PaymentForm,
    choices: Choices,
): List<String> {
    val says = mutableListOf<String>()

    fun symbol(asset: Long?) =
        choices.assets
            .firstOrNull { it.id == asset }
            ?.symbol
            .orEmpty()
    if (before.date != now.date || before.time != now.time) {
        says += "The date is now ${listOf(dayText(now.date), now.time).filter { it.isNotEmpty() }.joinToString(", ")}"
    }
    if (before.description != now.description) says += "The description is now ${now.description}"
    val old = (before.gave + before.received).associateBy { it.leg }
    val new = (now.gave + now.received).associateBy { it.leg }
    for ([leg, line] in new) {
        val was = old[leg]
        val name =
            line.account
                ?.name
                .orEmpty()
        val amount = "${line.amount} ${symbol(line.asset)}"
        if (was == null) {
            says += "$name now has an amount of $amount"
            continue
        }
        if (was.account != line.account) {
            says +=
                "${was.account
                    ?.name
                    .orEmpty()} is now $name"
        }
        if (was.amount != line.amount || was.asset != line.asset) says += "The amount of $name is now $amount"
        if (was.date != line.date || was.time != line.time) {
            says += "The date of $name is now ${listOfNotNull(line.date?.let(::dayText), line.time.ifEmpty { null }).joinToString(", ")}"
        }
        if (was.parts != line.parts) says += "What the amount of $name was made of changed"
    }
    for ([leg, line] in old) {
        if (leg !in new) {
            says +=
                "The amount of ${line.account
                    ?.name
                    .orEmpty()} is gone"
        }
    }
    if (before.fees != now.fees) says += "The fees changed"
    if (before.category != now.category) {
        val name = choices.categories.firstOrNull { it.id == now.category }?.name
        says += name?.let { "The category is now $it" } ?: "It has no category now"
    }
    if (before.details != now.details) says += "Its details changed"
    return says.distinct()
}
