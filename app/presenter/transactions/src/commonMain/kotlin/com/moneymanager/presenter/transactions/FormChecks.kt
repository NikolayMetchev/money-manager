package com.moneymanager.presenter.transactions

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.parts.typedTime
import kotlinx.datetime.LocalDate

private fun amountProblem(text: String): String? =
    when (val typed = typedAmount(text)) {
        TypedAmount.Empty -> "Type an amount"
        is TypedAmount.Wrong -> typed.reason
        is TypedAmount.Amount -> "Type an amount above zero".takeIf { typed.value <= BigDecimal.ZERO }
    }

private fun partProblem(part: FormPart): String? =
    when {
        part.description.isBlank() -> "Say what each part is"
        (typedAmount(part.amount, signed = true) as? TypedAmount.Amount) == null -> "Each part needs an amount"
        else -> null
    }

/** What is wrong with the date of an amount that has its own. */
private fun dateProblem(
    line: FormLine,
    today: LocalDate,
): String? =
    when {
        line.date != null && typedDate(line.date, today) == null -> "This isn't a date"
        line.time.isNotBlank() && typedTime(line.time) == null -> "This isn't a time"
        else -> null
    }

/**
 * Why [form] can't be saved, as far as the form can tell before it closes. What [open] showed and the person didn't touch
 * isn't checked, so a payment that a source says oddly can still be given a category.
 */
internal fun formProblems(
    open: OpenForm,
    form: PaymentForm,
    today: LocalDate,
    symbol: (Long) -> String,
): FormProblems {
    val before = open.form.gave + open.form.received
    val accounts = mutableMapOf<Pair<Side, Int>, String>()
    val amounts = mutableMapOf<Pair<Side, Int>, String>()
    val assets = mutableMapOf<Pair<Side, Int>, String>()
    val dates = mutableMapOf<Pair<Side, Int>, String>()
    for (side in Side.entries) {
        for ([index, line] in form.lines(side).withIndex()) {
            val was = line.leg?.let { leg -> before.firstOrNull { it.leg == leg } }
            val at = side to index
            if (line.account == null) {
                accounts[at] = if (side == Side.GAVE) "Choose the account that paid" else "Choose who was paid"
            }
            if (line.amount != was?.amount) amountProblem(line.amount)?.let { amounts[at] = it }
            if (line.asset == null && (was == null || was.asset != null)) assets[at] = "Choose what it was in"
            dateProblem(line, today)?.let { dates[at] = it }
        }
    }
    if (!form.more && form.to != null && form.to == form.from) accounts[Side.RECEIVED to 0] = "It can't go to where it came from"
    val fees = mutableMapOf<Int, String>()
    for ([index, fee] in form.fees.withIndex()) {
        val was = fee.leg?.let { leg -> open.form.fees.firstOrNull { it.leg == leg } }
        if (fee == was) continue
        val problem =
            when {
                fee.account == null || fee.account == FormAccount.Nobody -> "Choose the account that paid the fee"
                fee.asset == null -> "Choose what the fee was in"
                else -> amountProblem(fee.amount)
            }
        problem?.let { fees[index] = it }
    }
    val lines = form.gave + form.received
    val parts =
        lines
            .filter { line -> line.parts != before.firstOrNull { it.leg == line.leg }?.parts }
            .flatMap { it.parts }
            .firstNotNullOfOrNull(::partProblem)
    val touched = form.gave != open.form.gave || form.received != open.form.received || form.exchange != open.form.exchange
    return FormProblems(
        date = if (typedDate(form.date, today) == null) "This isn't a date" else null,
        time = if (form.time.isNotBlank() && typedTime(form.time) == null) "This isn't a time" else null,
        description =
            "A description can't be taken away".takeIf {
                open.transaction != null && form.description.isBlank() && open.form.description.isNotBlank()
            },
        accounts = accounts,
        amounts = amounts,
        assets = assets,
        fees = fees,
        parts = parts,
        dates = dates,
        whole = if (touched || open.transaction == null) wholeProblem(form, symbol) else null,
    )
}

private fun wholeProblem(
    form: PaymentForm,
    symbol: (Long) -> String,
): String? {
    if (form.exchange) {
        val gave = form.gave.mapNotNull { it.asset }.toSet()
        val got = form.received.mapNotNull { it.asset }.toSet()
        return "An exchange gives one thing for another".takeIf {
            form.gave.isEmpty() || form.received.isEmpty() || gave.any(got::contains)
        }
    }
    val apart = form.missing()
    return apart.firstOrNull()?.let { missingSentence(it, symbol(it.asset)) }
        ?: "An amount needs somewhere to go".takeIf {
            // A fee can be saved on its own: it goes from its account to that account's fee account.
            if (form.gave.isEmpty()) form.received.isNotEmpty() || form.fees.isEmpty() else form.received.isEmpty() && form.fees.isEmpty()
        }
}
