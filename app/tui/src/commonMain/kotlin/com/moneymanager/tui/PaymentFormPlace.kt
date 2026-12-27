package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.transactions.AccountScope
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.presenter.transactions.Choices
import com.moneymanager.presenter.transactions.Difference
import com.moneymanager.presenter.transactions.FieldAt
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.transactions.FormDetail
import com.moneymanager.presenter.transactions.FormFee
import com.moneymanager.presenter.transactions.FormLine
import com.moneymanager.presenter.transactions.FormPart
import com.moneymanager.presenter.transactions.FormProblems
import com.moneymanager.presenter.transactions.OpenForm
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.presenter.transactions.PutRight
import com.moneymanager.presenter.transactions.Side
import com.moneymanager.presenter.transactions.carried
import com.moneymanager.presenter.transactions.dated
import com.moneymanager.presenter.transactions.missing
import com.moneymanager.presenter.transactions.price
import com.moneymanager.presenter.transactions.putRight
import com.moneymanager.presenter.transactions.rest
import com.moneymanager.presenter.transactions.withFee
import com.moneymanager.presenter.transactions.withLine
import com.moneymanager.presenter.transactions.withPart

/** The form that changes [transaction], or adds a payment. */
internal data class PaymentFormRef(
    val transaction: Long?,
) : PageRef

internal val PAYMENT_FORM_KEYS = listOf(KeyBinding("Enter", "Change the field, or do what the line says"), KeyBinding("Esc", "Back"))

/** Joining [transaction] with another payment. */
internal data class JoinRef(
    val transaction: Long,
) : PageRef

/** What was typed into a form, which stays while the person is elsewhere. */
internal class PaymentFormState {
    var open by mutableStateOf<OpenForm?>(null)
    var form by mutableStateOf(PaymentForm())
    var problems by mutableStateOf(FormProblems())
    var says by mutableStateOf(emptyList<String>())
}

@Composable
internal fun PaymentFormPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val pages = scope.pages
    val payments = pages.payments
    val offered = ref as? AddPaymentRef
    val transaction = (ref as? PaymentFormRef)?.transaction
    val state = scope.session.paymentForms.getOrPut(ref) { PaymentFormState() }
    val read = read(pages.ledger, ref) { payments.openForm(transaction, pages.currentDay()) to payments.choices() }
    val value = read.value
    LaunchedEffect(value) {
        val [open, choices] = value ?: return@LaunchedEffect
        if (open == null) return@LaunchedEffect
        val before = state.open
        if (before == null) {
            state.form = offered?.form ?: open.form
            state.open =
                if (offered == null) open else OpenForm(null, PaymentForm(date = pages.currentDay().toString()), joins = offered.joins)
        } else if (transaction != null) {
            // What is typed stays, and what it wasn't typed into follows the payment.
            val now = carried(before, state.form, open, choices)
            state.form = now.form
            state.open = now.open
            if (now.says.isNotEmpty()) state.says = now.says
        }
    }
    val shown = state.open
    val form = state.form
    val lines =
        if (value == null || shown == null) {
            if (value != null && value.first == null) listOf(note("This payment is gone")) else waitingLines(read)
        } else {
            scope.formLines(shown, state, value.second, value.first == null)
        }
    val what = if (form.exchange) "exchange" else "payment"
    val title =
        when {
            transaction != null -> "Change the $what"
            form.exchange -> "Add an $what"
            else -> "Add a $what"
        }
    Page(listOf(heading(title)), lines, scope.session.cursor(ref), scope.width, scope.height)
}

private fun PlaceScope.formLines(
    open: OpenForm,
    state: PaymentFormState,
    choices: Choices,
    gone: Boolean,
): List<Line> = buildList { FormLines(this@formLines, this, open, state, choices).all(gone) }

/** The lines of the form, a function for each part of it. */
private class FormLines(
    private val scope: PlaceScope,
    private val lines: MutableList<Line>,
    private val open: OpenForm,
    private val state: PaymentFormState,
    private val choices: Choices,
) {
    private val pages = scope.pages
    private val payments = pages.payments

    fun all(gone: Boolean) {
        if (gone) add(Line("This payment is gone, so it can't be saved", color = Color.Red))
        if (state.says.isNotEmpty()) add(Line("It changed while this was open. ${state.says.joinToString(". ")}.", color = Color.Yellow))
        sides()
        fees()
        wholeForm()
        more()
        if (!gone) finish()
    }

    private fun add(line: Line) {
        val _ = lines.add(line)
    }

    private fun symbol(asset: Long?): String =
        choices.assets
            .firstOrNull { it.id == asset }
            ?.symbol
            .orEmpty()

    private fun change(to: PaymentForm) {
        state.form = to
    }

    private fun problem(what: String?) {
        if (what != null) add(Line("    $what", color = Color.Red))
    }

    private fun putBack(at: FieldAt) {
        open.corrections.filter { it.at == at && it.offeredOn(state.form) }.forEachIndexed { index, correction ->
            add(note("    ${correction.says}"))
            lines.offer(scope, "Put back", "put back $at $index") { change(correction.putBack(state.form)) }
        }
    }

    private fun assetField(
        label: String,
        asset: Long?,
        key: Any,
        apply: (Long?) -> Unit,
    ) = add(
        scope.choiceField(
            label,
            symbol(asset).ifEmpty { "choose" },
            choices.assets.mapNotNull { a -> a.id?.let { it to a.symbol } },
            asset,
            key,
        ) {
            apply(it)
        },
    )

    private fun accountField(
        label: String,
        account: FormAccount?,
        key: Any,
        apply: (FormAccount) -> Unit,
    ) = add(
        Line("$label: ${account?.name.orEmpty()}", key = key, open = {
            val names = choices.accounts.map { it.name }
            scope.pickOrType(label, listOf(FormAccount.Nobody.name) + names) { name ->
                val known = choices.accounts.firstOrNull { it.name == name }
                val id = (known?.key as? AccountKey.Linked)?.id
                apply(
                    when {
                        name == FormAccount.Nobody.name -> FormAccount.Nobody
                        id != null -> FormAccount.Known(id, name)
                        else -> FormAccount.Typed(name)
                    },
                )
            }
        }),
    )

    private fun sides() {
        val form = state.form
        val problems = state.problems
        for (side in Side.entries) {
            val here = form.lines(side)
            here.forEachIndexed { index, line ->
                fun put(to: FormLine) =
                    change(state.form.with(side, state.form.lines(side).mapIndexed { at, was -> if (at == index) to else was }))
                val from = if (side == Side.GAVE) "From" else "To"
                val words = if (form.more) "${if (side == Side.GAVE) "Gave" else "Received"} ${index + 1}" else from
                accountField(words, line.account, "account $side $index") { account ->
                    if (form.more) {
                        put(line.copy(account = account))
                    } else {
                        change(
                            if (side == Side.GAVE) state.form.from(account) else state.form.to(account),
                        )
                    }
                }
                problem(problems.accounts[side to index])
                // With two accounts, one amount is both sides.
                if (form.more || side == Side.GAVE) {
                    add(
                        scope.field("  Amount", line.amount, key = "amount $side $index") { typed ->
                            if (form.more) put(line.copy(amount = typed)) else change(state.form.amount(typed))
                        },
                    )
                    problem(problems.amounts[side to index])
                    assetField("  Asset", line.asset, "asset $side $index") { asset ->
                        if (form.more) put(line.copy(asset = asset)) else change(state.form.asset(asset))
                    }
                    problem(problems.assets[side to index])
                }
                line.parts.forEachIndexed { at, part ->
                    fun parts(to: List<FormPart>) = put(line.copy(parts = to))
                    add(
                        scope.field("    Part", part.description, key = "part $side $index $at") { typed ->
                            parts(line.parts.mapIndexed { i, was -> if (i == at) was.copy(description = typed) else was })
                        },
                    )
                    add(
                        scope.field("      Amount of it", part.amount, key = "part amount $side $index $at") { typed ->
                            parts(line.parts.mapIndexed { i, was -> if (i == at) was.copy(amount = typed) else was })
                        },
                    )
                    lines.offer(scope, "Take the part away", "no part $side $index $at") {
                        parts(line.parts.filterIndexed { i, _ -> i != at })
                    }
                }
                if (line.parts.isNotEmpty()) {
                    lines.offer(scope, "Another part", "more part $side $index") { change(state.form.withPart(side, index)) }
                    line.rest()?.let { rest ->
                        lines.offer(scope, "The rest ${rest.amount} as a part", "rest $side $index") {
                            change(state.form.withPart(side, index, rest))
                        }
                    }
                }
                if (form.dated) {
                    add(scope.field("  Date", line.date.orEmpty(), key = "date $side $index") { put(line.copy(date = it)) })
                    add(scope.field("  Time", line.time, key = "time $side $index") { put(line.copy(time = it)) })
                    problem(problems.dates[side to index])
                }
                if (form.more && here.size > 1) {
                    lines.offer(scope, "Take this amount away", "no line $side $index") {
                        change(state.form.with(side, state.form.lines(side).filterIndexed { at, _ -> at != index }))
                    }
                }
                line.leg?.let { leg ->
                    listOf(FieldAt.Account(leg), FieldAt.Amount(leg), FieldAt.Asset(leg), FieldAt.Date(leg)).forEach(::putBack)
                }
            }
        }
    }

    private fun fees() {
        val form = state.form
        val problems = state.problems
        form.fees.forEachIndexed { index, fee ->
            fun put(to: FormFee) = change(state.form.copy(fees = state.form.fees.mapIndexed { at, was -> if (at == index) to else was }))
            accountField("Fee ${index + 1} paid by", fee.account, "fee account $index") { put(fee.copy(account = it)) }
            add(scope.field("  Fee amount", fee.amount, key = "fee amount $index") { put(fee.copy(amount = it)) })
            assetField("  Fee asset", fee.asset, "fee asset $index") { put(fee.copy(asset = it)) }
            problem(problems.fees[index])
            lines.offer(scope, "Take the fee away", "no fee $index") {
                change(state.form.copy(fees = state.form.fees.filterIndexed { at, _ -> at != index }))
            }
        }
        problem(problems.parts)
        problem(problems.whole)
        form.missing().forEach { gap ->
            if (form.more) {
                add(Line("  ${gap.amount} ${symbol(gap.asset)} doesn't add up", color = Color.Yellow))
                lines.offer(scope, "The rest was a fee", "fee right ${gap.asset}") { change(state.form.putRight(gap, PutRight.Fee)) }
                lines.offer(scope, "The rest goes to Unidentified", "nobody right ${gap.asset}") {
                    change(state.form.putRight(gap, PutRight.Nobody))
                }
            }
        }
        form.price(::symbol)?.let { add(note("  $it")) }
    }

    private fun wholeForm() {
        val form = state.form
        val problems = state.problems
        if (!form.dated) {
            putBack(FieldAt.Date())
            add(scope.field("Date", form.date) { change(state.form.copy(date = it)) })
            add(scope.field("Time", form.time) { change(state.form.copy(time = it)) })
            problem(problems.date)
            problem(problems.time)
        }
        add(scope.field("Description", form.description) { change(state.form.copy(description = it)) })
        problem(problems.description)
        putBack(FieldAt.Description)
        val categories = listOf<Pair<Long?, String>>(null to "No category") + choices.categories.map { it.id to it.name }
        val category = choices.categories.firstOrNull { it.id == form.category }?.name ?: "No category"
        add(scope.choiceField("Category", category, categories, form.category) { change(state.form.copy(category = it)) })
        form.details.forEachIndexed { index, detail ->
            fun put(to: FormDetail) =
                change(state.form.copy(details = state.form.details.mapIndexed { at, was -> if (at == index) to else was }))
            add(scope.field("Detail name", detail.name, key = "detail $index") { put(detail.copy(name = it)) })
            add(scope.field("Detail value", detail.value, key = "detail value $index") { put(detail.copy(value = it)) })
        }
    }

    private fun more() {
        val form = state.form
        add(heading("Add"))
        if (!form.more) lines.offer(scope, "Another account") { change(state.form.copy(more = true).withLine(Side.RECEIVED)) }
        if (form.more) {
            lines.offer(scope, "Another amount given") { change(state.form.withLine(Side.GAVE)) }
            lines.offer(scope, "Another amount received") { change(state.form.withLine(Side.RECEIVED)) }
        }
        lines.offer(scope, "A fee") { change(state.form.withFee()) }
        if (form.received
                .firstOrNull()
                ?.parts
                .isNullOrEmpty()
        ) {
            lines.offer(scope, "What it was made of") { change(state.form.withPart()) }
        }
        lines.offer(scope, "A detail") { change(state.form.copy(details = state.form.details + FormDetail("", ""))) }
        if (!form.exchange) {
            lines.offer(scope, "It is an exchange") { change(state.form.copy(more = true, exchange = true)) }
        } else if (open.transaction == null) {
            lines.offer(scope, "It is a payment") { change(state.form.copy(exchange = false)) }
        }
        add(heading(""))
    }

    private fun finish() {
        lines.offer(scope, if (open.transaction == null) "Add it" else "Save") {
            state.problems = payments.problems(open, state.form, pages.currentDay(), ::symbol)
            if (state.problems.none) {
                scope.act { scope.send(open, state, payments.accountScope(open, state.form)) }
            }
        }
        if (open.transaction == null) lines.sameAlready(scope, state)
    }
}

/** Saves the form, asking first how far a changed account goes. */
private suspend fun PlaceScope.send(
    open: OpenForm,
    state: PaymentFormState,
    question: AccountScope?,
) {
    var everywhere: AccountScope? = null
    if (question != null) {
        val statement = question.statement
        if (statement != null) {
            if (!prompter.confirm(
                    "${question.old.name}'s own statement, ${statement.name}, lists this payment. Change only this payment",
                    default = false,
                )
            ) {
                return
            }
        } else if (prompter
                .confirm("Change all ${question.count} payments that say ${question.old.name} to ${question.new.name}", default = false)
        ) {
            everywhere = question
        }
    }
    pages.payments.save(open, state.form, pages.currentDay(), everywhere)
    // A form opened again starts at its top, not at the line that saved the last one.
    session.paymentForms.filterValues { it === state }.keys.toList().forEach {
        session.paymentForms.remove(it)
        session.cursors.remove(it)
    }
    session.back()
}

private fun MutableList<Line>.sameAlready(
    scope: PlaceScope,
    state: PaymentFormState,
) {
    val same = scope.session.alreadyThere
    offer(scope, "Look for the same payment", writes = false) {
        scope.act { scope.session.alreadyThere = scope.pages.payments.alreadyThere(state.form, scope.pages.currentDay()) }
    }
    same.forEach { found ->
        add(
            Line(
                "  ${found.words}",
                key = "same ${found.transaction}",
                color = Color.Yellow,
                open = { scope.session.openTransaction(found.transaction) },
            ),
        )
    }
}

/** Joining `ref`'s payment with another. */
internal class JoinState {
    var other by mutableStateOf<Long?>(null)
    var answer by mutableStateOf<Difference?>(null)
}

@Composable
internal fun JoinPlace(
    scope: PlaceScope,
    ref: JoinRef,
) {
    val joining = scope.pages.payments.joining
    val state = scope.session.joinStates.getOrPut(ref) { JoinState() }
    val other = state.other
    val read =
        read(scope.pages.ledger, ref, other) { joining.choices(ref.transaction) to other?.let { joining.compare(ref.transaction, it) } }
    val value = read.value
    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            val [choices, comparison] = value
            buildList {
                add(heading("Which payment is the same one?"))
                choices.forEach { choice ->
                    val side = choice.side
                    val mark = if (side.transaction == other) "●" else "○"
                    add(
                        Line(
                            columns(
                                "$mark ${side.source} · ${side.date} · ${side.account} · ${choice.note}",
                                side.amount.toString(),
                                scope.width,
                            ),
                            key = side.transaction,
                            open = {
                                state.other = side.transaction
                                state.answer = null
                            },
                        ),
                    )
                }
                if (choices.isEmpty()) add(note("Nothing looks like it"))
                if (comparison != null) {
                    listOf(comparison.first, comparison.second).forEach { side ->
                        add(heading("${side.source}: ${side.date}, ${side.amount}, ${side.account}"))
                        add(note("  ${side.otherSide} · ${side.description}"))
                    }
                    listOf(comparison.datesApart, comparison.amountsApart).filter(String::isNotEmpty).forEach { add(note(it)) }
                    comparison.remarks.forEach { add(note(it)) }
                    comparison.cannot?.let { add(Line(it, color = Color.Red)) }
                    comparison.question?.let { add(heading(it)) }
                    comparison.answers.forEach { answer ->
                        add(tick(answer.words, state.answer == answer, key = "answer ${answer.words}") { state.answer = answer })
                    }
                    if (other != null && comparison.ready(state.answer)) {
                        offer(scope, "They are one") {
                            scope.saving({ scope.session.back() }) { joining.ask(ref.transaction, other, state.answer) }
                        }
                    }
                }
            }
        }
    Page(listOf(heading("Join with another")), lines, scope.session.cursor(ref), scope.width, scope.height)
}
