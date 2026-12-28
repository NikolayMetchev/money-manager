package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.transactions.Choices
import com.moneymanager.presenter.transactions.FieldAt
import com.moneymanager.presenter.transactions.FormFee
import com.moneymanager.presenter.transactions.FormLine
import com.moneymanager.presenter.transactions.FormPart
import com.moneymanager.presenter.transactions.FormProblems
import com.moneymanager.presenter.transactions.Missing
import com.moneymanager.presenter.transactions.OpenForm
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.presenter.transactions.PutRight
import com.moneymanager.presenter.transactions.Side
import com.moneymanager.presenter.transactions.largestLines
import com.moneymanager.presenter.transactions.missing
import com.moneymanager.presenter.transactions.missingSentence
import com.moneymanager.presenter.transactions.partsSentence
import com.moneymanager.presenter.transactions.price
import com.moneymanager.presenter.transactions.putRight
import com.moneymanager.presenter.transactions.rest
import com.moneymanager.presenter.transactions.withLine
import com.moneymanager.presenter.transactions.withPart
import com.moneymanager.ui.components.AmountInput
import com.moneymanager.ui.components.DateInput
import com.moneymanager.ui.components.Picker
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.TimeInput
import com.moneymanager.ui.components.Words
import kotlinx.datetime.LocalDate

private fun Choices.symbol(asset: Long?): String = assets.firstOrNull { it.id == asset }?.symbol.orEmpty()

/** The accounts and amounts of the form: two accounts and one amount, or each amount with its own field. */
@Composable
internal fun Amounts(
    open: OpenForm,
    form: PaymentForm,
    choices: Choices,
    problems: FormProblems,
    today: LocalDate,
    onChange: (PaymentForm) -> Unit,
) {
    if (form.more) {
        ManyAmounts(open, form, choices, problems, today, onChange)
    } else {
        TwoAccounts(open, form, choices, problems, today, onChange)
    }
}

@Composable
private fun TwoAccounts(
    open: OpenForm,
    form: PaymentForm,
    choices: Choices,
    problems: FormProblems,
    today: LocalDate,
    onChange: (PaymentForm) -> Unit,
) {
    val legs = listOfNotNull(form.gave.firstOrNull()?.leg, form.received.firstOrNull()?.leg)
    AccountPicker("From", form.from, choices.accounts, problems.from, { onChange(form.from(it)) })
    form.gave
        .firstOrNull()
        ?.leg
        ?.let { SaidUnder(open, form, FieldAt.Account(it), onChange) }
    AccountPicker("To", form.to, choices.accounts, problems.to, { onChange(form.to(it)) })
    form.received
        .firstOrNull()
        ?.leg
        ?.let { SaidUnder(open, form, FieldAt.Account(it), onChange) }
    AmountInput(form.amount, { onChange(form.amount(it)) }, choices.symbol(form.asset), problem = problems.amount)
    // Both sides are one amount, so what a source says of either is said once.
    legs
        .firstOrNull { leg -> open.corrections.any { it.at == FieldAt.Amount(leg) } }
        ?.let { SaidUnder(open, form, FieldAt.Amount(it), onChange) }
    AssetPicker(form.asset, choices, problems.asset) { onChange(form.asset(it)) }
    legs
        .firstOrNull { leg -> open.corrections.any { it.at == FieldAt.Asset(leg) } }
        ?.let { SaidUnder(open, form, FieldAt.Asset(it), onChange) }
    for ([at, account] in listOf(Side.GAVE to form.from, Side.RECEIVED to form.to)) {
        DatedAt(open, form, at, 0, "Date at ${account?.name.orEmpty()}", problems, today, onChange)
    }
    val side =
        if (form.received
                .firstOrNull()
                ?.parts
                .isNullOrEmpty()
        ) {
            Side.GAVE
        } else {
            Side.RECEIVED
        }
    val line = form.lines(side).firstOrNull()
    if (line != null && line.parts.isNotEmpty()) Parts(form, side, 0, choices, problems, onChange)
}

@Composable
private fun AssetPicker(
    chosen: Long?,
    choices: Choices,
    error: String?,
    modifier: Modifier = Modifier,
    onChoose: (Long) -> Unit,
) {
    Picker(
        "In",
        choices.symbol(chosen),
        { query ->
            PickerRows(
                choices.assets.matching(query) { it.symbol }.mapNotNull { asset ->
                    asset.id?.let { id -> PickerRow(asset.symbol) { onChoose(id) } }
                },
            )
        },
        modifier,
        error = error,
    )
}

@Composable
private fun ManyAmounts(
    open: OpenForm,
    form: PaymentForm,
    choices: Choices,
    problems: FormProblems,
    today: LocalDate,
    onChange: (PaymentForm) -> Unit,
) {
    // Hundreds of amounts, as when small coins are swept, show the largest until the rest are asked for.
    var all by remember(open.transaction) { mutableStateOf(false) }
    val largest = remember(open) { form.largestLines() }
    val hidden = mutableListOf<Pair<Side, Int>>()
    for (side in Side.entries) {
        Words(if (side == Side.GAVE) "Gave" else "Received", style = Theme.type.name)
        form.lines(side).indices.forEach { index ->
            val at = side to index
            // One that was added, or has something wrong with it, is always shown.
            val needed = form.lines(side)[index].leg == null || problems.about(at)
            if (all || at in largest || needed) {
                Line(open, form, side, index, choices, problems, today, onChange)
            } else {
                hidden += at
            }
        }
        if (side == Side.RECEIVED) form.price { choices.symbol(it) }?.let { Words(it, style = Theme.type.small) }
        TextAction(
            PageAction(if (side == Side.GAVE) "Add one that gave" else "Add an account") { onChange(form.withLine(side)) },
        )
    }
    if (hidden.isNotEmpty()) TextAction(PageAction("${counted(hidden.size)} more") { all = true })
    if (form.fees.isNotEmpty()) Words("Fee", style = Theme.type.name)
    form.fees.forEachIndexed { index, fee -> Fee(open, form, fee, index, choices, problems, onChange) }
    form.missing().forEach { Wanting(form, it, choices, onChange) }
    problems.whole?.takeIf { form.exchange }?.let { Words(it, color = Theme.colours.wrong) }
}

/** What doesn't add up, and the ways to put it right. */
@Composable
private fun Wanting(
    form: PaymentForm,
    missing: Missing,
    choices: Choices,
    onChange: (PaymentForm) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Words(missingSentence(missing, choices.symbol(missing.asset)), color = Theme.colours.wrong)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val short = if (missing.gaveMore) Side.RECEIVED else Side.GAVE
            form.lines(short).forEachIndexed { index, line ->
                val name = line.account?.name
                if (name != null && line.asset == missing.asset) {
                    TextAction(PageAction("Give the rest to $name") { onChange(form.putRight(missing, PutRight.GiveTo(index))) })
                }
            }
            if (missing.gaveMore) {
                TextAction(PageAction("It was a fee") { onChange(form.putRight(missing, PutRight.Fee)) })
            }
            TextAction(PageAction("Nobody knows") { onChange(form.putRight(missing, PutRight.Nobody)) })
        }
    }
}

@Composable
private fun Line(
    open: OpenForm,
    form: PaymentForm,
    side: Side,
    index: Int,
    choices: Choices,
    problems: FormProblems,
    today: LocalDate,
    onChange: (PaymentForm) -> Unit,
) {
    val line = form.lines(side)[index]
    val at = side to index

    fun change(changed: FormLine) =
        onChange(form.with(side, form.lines(side).mapIndexed { place, was -> if (place == index) changed else was }))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AccountPicker(
            "Account",
            line.account,
            choices.accounts,
            problems.accounts[at],
            { change(line.copy(account = it)) },
            Modifier.weight(2f),
        )
        AmountInput(
            line.amount,
            { change(line.copy(amount = it)) },
            choices.symbol(line.asset),
            Modifier.weight(1f),
            problem = problems.amounts[at],
        )
        AssetPicker(line.asset, choices, problems.assets[at], Modifier.weight(1f)) { change(line.copy(asset = it)) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        line.leg?.let { open.saidBy[it] }?.let { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
        // What a source says can only be changed; what a person added can go.
        if ((line.leg == null || line.leg in open.added) && form.lines(side).size > 1) {
            TextAction(PageAction("Remove") { onChange(form.with(side, form.lines(side).filterIndexed { place, _ -> place != index })) })
        }
        if (line.parts.isEmpty()) TextAction(PageAction("What it was made of") { onChange(form.withPart(side, index)) })
    }
    line.leg?.let { leg ->
        SaidUnder(open, form, FieldAt.Account(leg), onChange)
        SaidUnder(open, form, FieldAt.Amount(leg), onChange)
        SaidUnder(open, form, FieldAt.Asset(leg), onChange)
    }
    DatedAt(open, form, side, index, "Date", problems, today, onChange)
    if (line.parts.isNotEmpty()) Parts(form, side, index, choices, problems, onChange)
}

@Composable
private fun Fee(
    open: OpenForm,
    form: PaymentForm,
    fee: FormFee,
    index: Int,
    choices: Choices,
    problems: FormProblems,
    onChange: (PaymentForm) -> Unit,
) {
    fun change(changed: FormFee) = onChange(form.copy(fees = form.fees.mapIndexed { at, was -> if (at == index) changed else was }))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AccountPicker(
            "Paid by",
            fee.account,
            choices.accounts,
            problems.fees[index],
            { change(fee.copy(account = it)) },
            Modifier.weight(2f),
        )
        AmountInput(fee.amount, { change(fee.copy(amount = it)) }, choices.symbol(fee.asset), Modifier.weight(1f), label = "Fee")
        AssetPicker(fee.asset, choices, null, Modifier.weight(1f)) { change(fee.copy(asset = it)) }
    }
    if (fee.leg == null || fee.leg in open.added) {
        TextAction(PageAction("Remove") { onChange(form.copy(fees = form.fees.filterIndexed { at, _ -> at != index })) })
    }
}

/** What an amount was made of. The parts need not add up, and never change the amount. */
@Composable
private fun Parts(
    form: PaymentForm,
    side: Side,
    index: Int,
    choices: Choices,
    problems: FormProblems,
    onChange: (PaymentForm) -> Unit,
) {
    val line = form.lines(side)[index]

    fun change(parts: List<FormPart>) =
        onChange(form.with(side, form.lines(side).mapIndexed { at, was -> if (at == index) was.copy(parts = parts) else was }))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Words("What was the ${line.amount} ${choices.symbol(line.asset)} made of?", style = Theme.type.name)
        line.parts.forEachIndexed { at, part ->
            fun changed(new: FormPart) = change(line.parts.mapIndexed { place, was -> if (place == at) new else was })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextInput(part.description, { changed(part.copy(description = it)) }, "Part", Modifier.weight(2f))
                AmountInput(
                    part.amount,
                    { changed(part.copy(amount = it)) },
                    choices.symbol(line.asset),
                    Modifier.weight(1f),
                    label = "Part's amount",
                    signed = true,
                )
                TextAction(PageAction("Remove") { change(line.parts.filterIndexed { place, _ -> place != at }) })
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            TextAction(PageAction("Add a part") { change(line.parts + FormPart()) })
            line.rest()?.takeIf { !it.amount.startsWith("-") }?.let { rest ->
                TextAction(PageAction("Fill in the rest") { change(line.parts + rest) })
            }
            partsSentence(line, choices.symbol(line.asset))?.let { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
        }
        problems.parts?.let { Words(it, color = Theme.colours.wrong) }
    }
}

/** The date and time of one amount, where the amounts have their own. */
@Composable
private fun DatedAt(
    open: OpenForm,
    form: PaymentForm,
    side: Side,
    index: Int,
    label: String,
    problems: FormProblems,
    today: LocalDate,
    onChange: (PaymentForm) -> Unit,
) {
    val line = form.lines(side).getOrNull(index) ?: return
    val date = line.date ?: return

    fun change(changed: FormLine) = onChange(form.with(side, form.lines(side).mapIndexed { at, was -> if (at == index) changed else was }))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DateInput(date, { change(line.copy(date = it)) }, today, Modifier.weight(1f), label = label)
        TimeInput(line.time, { change(line.copy(time = it)) }, Modifier.weight(1f))
    }
    problems.dates[side to index]?.let { Words(it, color = Theme.colours.wrong) }
    line.leg?.let { SaidUnder(open, form, FieldAt.Date(it), onChange) }
}

private fun FormProblems.about(at: Pair<Side, Int>): Boolean = listOf(accounts, amounts, assets, dates).any { at in it }
