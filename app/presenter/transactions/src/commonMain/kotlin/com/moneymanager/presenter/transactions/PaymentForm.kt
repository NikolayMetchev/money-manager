package com.moneymanager.presenter.transactions

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.largest
import com.moneymanager.presenter.parts.priceSentence
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.query.UNIDENTIFIED_ACCOUNT

/** An account as a form holds it: one that is there, one that is typed and made with the save, or nobody. */
sealed interface FormAccount {
    val name: String

    data class Known(
        val id: Long,
        override val name: String,
    ) : FormAccount

    data class Typed(
        override val name: String,
    ) : FormAccount

    /** "Nobody knows": the amount waits on Unidentified for another source. */
    data object Nobody : FormAccount {
        override val name: String = UNIDENTIFIED_ACCOUNT
    }
}

data class FormDetail(
    val name: String,
    val value: String,
)

/** Part of an amount, as an item on a receipt: [amount] is signed as it is read, so a discount is negative. */
data class FormPart(
    val description: String = "",
    val amount: String = "",
)

/** The side of a payment that a line is on. */
enum class Side { GAVE, RECEIVED }

/** One amount of the form. It is typed without a sign: the side that it is on says which way it went. */
data class FormLine(
    val account: FormAccount? = null,
    val amount: String = "",
    val asset: Long? = null,
    /** The amount of the transaction that it is, or null for one that is added. */
    val leg: Long? = null,
    val parts: List<FormPart> = emptyList(),
    /** Its own date, or null where the form has one date for every amount. */
    val date: String? = null,
    /** Blank if only its date is known. */
    val time: String = "",
)

/** A fee that the account [account] paid. */
data class FormFee(
    val account: FormAccount? = null,
    val amount: String = "",
    val asset: Long? = null,
    /** The amount of the transaction that is the fee, or null for one that is added. */
    val leg: Long? = null,
)

/** What the form of a payment holds, as it was typed. */
data class PaymentForm(
    val date: String = "",
    /** Blank if only the date is known. */
    val time: String = "",
    val description: String = "",
    val gave: List<FormLine> = listOf(FormLine()),
    val received: List<FormLine> = listOf(FormLine()),
    val fees: List<FormFee> = emptyList(),
    /** What was given needn't add up to what was received. */
    val exchange: Boolean = false,
    /** Each amount has its own field, as for more than two accounts. */
    val more: Boolean = false,
    val category: Long? = null,
    val details: List<FormDetail> = emptyList(),
    /** The decisions that "Put back" takes back with the save. */
    val putBack: Set<Long> = emptySet(),
) {
    /** The one account that paid, in the form of two accounts. */
    val from: FormAccount? get() = gave.firstOrNull()?.account
    val to: FormAccount? get() = received.firstOrNull()?.account
    val amount: String get() = gave.firstOrNull()?.amount.orEmpty()
    val asset: Long? get() = gave.firstOrNull()?.asset

    fun lines(side: Side): List<FormLine> = if (side == Side.GAVE) gave else received

    fun with(
        side: Side,
        lines: List<FormLine>,
    ): PaymentForm = if (side == Side.GAVE) copy(gave = lines) else copy(received = lines)

    fun from(account: FormAccount?): PaymentForm = copy(gave = gave.first { it.copy(account = account) })

    fun to(account: FormAccount?): PaymentForm = copy(received = received.first { it.copy(account = account) })

    /** Both sides of a payment between two accounts are one amount. */
    fun amount(text: String): PaymentForm =
        copy(gave = gave.first { it.copy(amount = text) }, received = received.first { it.copy(amount = text) })

    fun asset(asset: Long?): PaymentForm =
        copy(gave = gave.first { it.copy(asset = asset) }, received = received.first { it.copy(asset = asset) })

    private fun List<FormLine>.first(change: (FormLine) -> FormLine): List<FormLine> =
        if (isEmpty()) listOf(change(FormLine())) else listOf(change(first())) + drop(1)
}

/** What doesn't add up in one asset. */
data class Missing(
    val asset: Long,
    val amount: BigDecimal,
    /** More was given than received, else the other way round. */
    val gaveMore: Boolean,
)

private fun text(amount: String): BigDecimal = (typedAmount(amount) as? TypedAmount.Amount)?.value ?: BigDecimal.ZERO

/** By how much each asset doesn't add up. What is exchanged needn't, and a fee is paid and received by itself. */
fun PaymentForm.missing(): List<Missing> {
    if (exchange) return emptyList()
    val assets = (gave + received).mapNotNull { it.asset }.distinct()
    return assets.mapNotNull { asset ->
        fun sum(lines: List<FormLine>) =
            lines.filter { it.asset == asset }.fold(BigDecimal.ZERO) { total, line -> total + text(line.amount) }
        val apart = sum(gave) - sum(received)
        Missing(asset, apart.abs(), apart > BigDecimal.ZERO).takeIf { apart.compareTo(BigDecimal.ZERO) != 0 }
    }
}

/** A way to put right what doesn't add up. */
sealed interface PutRight {
    /** The rest goes to the line [index] of the side that has too little. */
    data class GiveTo(
        val index: Int,
    ) : PutRight

    /** The rest was a fee, paid by the account of the first amount that was given. */
    data object Fee : PutRight

    /** The rest goes to Unidentified. */
    data object Nobody : PutRight
}

fun PaymentForm.putRight(
    missing: Missing,
    how: PutRight,
): PaymentForm {
    val short = if (missing.gaveMore) Side.RECEIVED else Side.GAVE
    return when (how) {
        is PutRight.GiveTo -> {
            val lines = lines(short)
            val line = lines.getOrNull(how.index) ?: return this
            val amount = (text(line.amount) + missing.amount).toString()
            with(short, lines.mapIndexed { at, was -> if (at == how.index) was.copy(amount = amount) else was })
        }

        PutRight.Nobody -> {
            with(short, lines(short) + FormLine(FormAccount.Nobody, missing.amount.toString(), missing.asset))
        }

        PutRight.Fee -> {
            val index = gave.indexOfFirst { it.asset == missing.asset }
            val paid = gave.getOrNull(index) ?: return this
            val rest = text(paid.amount) - missing.amount
            val left =
                if (rest > BigDecimal.ZERO) {
                    gave.mapIndexed { at, was -> if (at == index) was.copy(amount = rest.toString()) else was }
                } else {
                    gave.filterIndexed { at, _ -> at != index }
                }
            copy(gave = left, fees = fees + FormFee(paid.account, missing.amount.toString(), missing.asset))
        }
    }
}

/** What the parts of an amount leave over, or take too much when negative. Zero when there are none. */
fun FormLine.notItemised(): BigDecimal {
    if (parts.isEmpty()) return BigDecimal.ZERO
    val said =
        parts.fold(BigDecimal.ZERO) { total, part ->
            total + ((typedAmount(part.amount, signed = true) as? TypedAmount.Amount)?.value ?: BigDecimal.ZERO)
        }
    return text(amount) - said
}

/** Why a form can't be saved, by the field that says it. */
data class FormProblems(
    val date: String? = null,
    val time: String? = null,
    val description: String? = null,
    /** By the side and place of the line. */
    val accounts: Map<Pair<Side, Int>, String> = emptyMap(),
    val amounts: Map<Pair<Side, Int>, String> = emptyMap(),
    val assets: Map<Pair<Side, Int>, String> = emptyMap(),
    val fees: Map<Int, String> = emptyMap(),
    val parts: String? = null,
    /** By the side and place of the line, where each amount has its own date. */
    val dates: Map<Pair<Side, Int>, String> = emptyMap(),
    /** What is wrong with the whole: it doesn't add up, or an exchange of one thing. */
    val whole: String? = null,
) {
    val none: Boolean get() = this == FormProblems()

    val from: String? get() = accounts[Side.GAVE to 0]
    val to: String? get() = accounts[Side.RECEIVED to 0]
    val amount: String? get() = amounts[Side.GAVE to 0] ?: amounts[Side.RECEIVED to 0]
    val asset: String? get() = assets[Side.GAVE to 0] ?: assets[Side.RECEIVED to 0]
}

/** [this] with one more amount on [side], in the form that has a field for each. */
fun PaymentForm.withLine(side: Side): PaymentForm = copy(more = true).with(side, lines(side) + FormLine(asset = asset))

/** [this] with a fee, paid at first by the account that paid. */
fun PaymentForm.withFee(): PaymentForm = copy(more = true, fees = fees + FormFee(account = from, asset = asset))

/** [this] with a part of the amount at [index] of [side]: of what was received, unless another is said. */
fun PaymentForm.withPart(
    side: Side = Side.RECEIVED,
    index: Int = 0,
    part: FormPart = FormPart(),
): PaymentForm = with(side, lines(side).mapIndexed { at, line -> if (at == index) line.copy(parts = line.parts + part) else line })

/** The part that takes what the others of an amount leave over. */
fun FormLine.rest(): FormPart? = notItemised().takeIf { it.compareTo(BigDecimal.ZERO) != 0 }?.let { FormPart("The rest", it.toString()) }

/** The amounts were counted on different days, so each has its own date in place of the form's one. */
val PaymentForm.dated: Boolean get() = (gave + received).any { it.date != null }

/** "1 BTC was 15 ETH", while one thing is given for one other and both amounts are typed. */
fun PaymentForm.price(symbol: (Long) -> String): String? {
    if (!exchange) return null

    fun side(lines: List<FormLine>): Pair<Long, BigDecimal>? {
        val asset = lines.map { it.asset }.distinct().singleOrNull() ?: return null
        return asset to lines.fold(BigDecimal.ZERO) { total, line -> total + text(line.amount) }
    }
    val [gaveAsset, gaveAmount] = side(gave) ?: return null
    val [gotAsset, gotAmount] = side(received) ?: return null
    if (gaveAsset == gotAsset) return null
    return priceSentence(gaveAmount, symbol(gaveAsset), gotAmount, symbol(gotAsset))
}

/** The amounts that are shown of a form that has hundreds, by side and place: the largest. */
fun PaymentForm.largestLines(): Set<Pair<Side, Int>> {
    val places = Side.entries.flatMap { side -> lines(side).indices.map { side to it } }

    fun line(at: Pair<Side, Int>) = lines(at.first)[at.second]
    return largest(places, { line(it).asset }, { text(line(it).amount) }).mapTo(mutableSetOf()) { places[it] }
}
