package com.moneymanager.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.transactions.AccountChoice
import com.moneymanager.pages.transactions.Choices
import com.moneymanager.pages.transactions.FormAccount
import com.moneymanager.pages.transactions.FormDetail
import com.moneymanager.pages.transactions.FormProblems
import com.moneymanager.pages.transactions.OpenForm
import com.moneymanager.pages.transactions.PaymentForm
import com.moneymanager.pages.transactions.TransactionPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AmountInput
import com.moneymanager.screens.parts.DateInput
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.Form
import com.moneymanager.screens.parts.Picker
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.TimeInput
import com.moneymanager.screens.parts.Words
import kotlinx.datetime.LocalDate

/** The form of a payment: to add one, or to change [transaction]. */
@Composable
internal fun PaneScope.PaymentFormPage(
    pages: TransactionPages,
    transaction: Long?,
    today: LocalDate,
    sent: Sent?,
    onSend: (Sent) -> Unit,
) {
    // Read once: what is typed stays, whatever is saved meanwhile.
    var opened by remember(transaction) { mutableStateOf<OpenForm?>(sent?.open) }
    val result by read(pages, transaction) { pages.openForm(transaction, today) to pages.choices() }
    val title = if (transaction == null) "Add a payment" else "Change the payment"
    ReadContent(result) { [open, choices] ->
        LaunchedEffect(open) { if (opened == null) opened = open }
        val shown = opened
        if (shown == null) {
            DetailPage(title, back = back) { if (open == null) item { Words("This payment is gone") } }
        } else {
            DetailPage(title, back = back) {
                item { Fields(pages, shown, sent?.form ?: shown.form, choices, today, onSend) }
            }
        }
    }
}

@Composable
private fun PaneScope.Fields(
    pages: TransactionPages,
    open: OpenForm,
    start: PaymentForm,
    choices: Choices,
    today: LocalDate,
    onSend: (Sent) -> Unit,
) {
    var form by remember(open) { mutableStateOf(start) }
    var problems by remember(open) { mutableStateOf(FormProblems()) }

    fun send() {
        problems = pages.problems(open, form, today)
        if (!problems.none) return
        onSend(Sent(open, form))
        pages.save(open, form, today)
        close()
    }
    val adding = open.transaction == null
    Form(PageAction(if (adding) "Add" else "Save", run = ::send), onCancel = { close() }) {
        open.locked?.let { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
        if (open.locked == null) {
            AccountPicker("From", form.from, choices.accounts, problems.from) { form = form.copy(from = it) }
            AccountPicker("To", form.to, choices.accounts, problems.to) {
                form = form.copy(to = it)
            }
            val symbol = choices.assets.firstOrNull { it.id == form.asset }?.symbol
            AmountInput(form.amount, { form = form.copy(amount = it) }, symbol.orEmpty(), problem = problems.amount)
            Picker(
                "In",
                symbol.orEmpty(),
                { query ->
                    PickerRows(
                        choices.assets.matching(query) { it.symbol }.mapNotNull { asset ->
                            asset.id?.let { id -> PickerRow(asset.symbol) { form = form.copy(asset = id) } }
                        },
                    )
                },
                error = problems.asset,
            )
        }
        DateInput(form.date, { form = form.copy(date = it) }, today)
        TimeInput(form.time, { form = form.copy(time = it) })
        problems.date?.let { Words(it, color = Theme.colours.wrong) }
        TextInput(form.description, { form = form.copy(description = it) }, "Description", error = problems.description)
        CategoryPicker(form.category, choices) { form = form.copy(category = it) }
        // A new payment to someone takes the category that the last one to them was given.
        val payee = (form.to as? FormAccount.Known)?.id
        LaunchedEffect(payee) {
            if (adding && payee != null && form.category == null) {
                val suggested = pages.suggestedCategory(payee)
                if (form.category == null) form = form.copy(category = suggested)
            }
        }
        Details(form.details) { form = form.copy(details = it) }
    }
}

@Composable
internal fun AccountPicker(
    label: String,
    chosen: FormAccount?,
    accounts: List<AccountChoice>,
    error: String?,
    onChoose: (FormAccount) -> Unit,
) {
    Picker(
        label,
        chosen?.name.orEmpty(),
        { query ->
            val typed = query.trim()
            val new = typed.isNotEmpty() && accounts.none { it.name.equals(typed, ignoreCase = true) }
            PickerRows(
                accounts.matching(query) { it.name }.map { account ->
                    PickerRow(account.name) {
                        val key = account.key
                        onChoose(
                            if (key is AccountKey.Linked) FormAccount.Known(key.id, account.name) else FormAccount.Typed(account.name),
                        )
                    }
                },
                if (new) listOf(PickerRow("+ New account: $typed") { onChoose(FormAccount.Typed(typed)) }) else emptyList(),
            )
        },
        error = error,
    )
}

@Composable
internal fun CategoryPicker(
    chosen: Long?,
    choices: Choices,
    onChoose: (Long?) -> Unit,
) {
    Picker(
        "Category",
        choices.categories
            .firstOrNull { it.id == chosen }
            ?.name
            .orEmpty(),
        { query ->
            PickerRows(
                choices.categories.matching(query) { it.name }.map { category ->
                    PickerRow(category.name) { onChoose(category.id) }
                },
                listOf(PickerRow("No category") { onChoose(null) }),
            )
        },
    )
}

@Composable
private fun Details(
    details: List<FormDetail>,
    onChange: (List<FormDetail>) -> Unit,
) {
    fun change(
        index: Int,
        detail: FormDetail,
    ) = onChange(details.mapIndexed { at, was -> if (at == index) detail else was })
    details.forEachIndexed { index, detail ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(detail.name, { change(index, detail.copy(name = it)) }, "Detail", Modifier.weight(1f))
            TextInput(detail.value, { change(index, detail.copy(value = it)) }, "Value", Modifier.weight(1f))
            TextAction(PageAction("Remove") { onChange(details.filterIndexed { at, _ -> at != index }) })
        }
    }
    TextAction(PageAction("Add a detail") { onChange(details + FormDetail("", "")) })
}
