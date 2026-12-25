package com.moneymanager.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.pages.transactions.ADDING
import com.moneymanager.pages.transactions.AccountChoice
import com.moneymanager.pages.transactions.AccountScope
import com.moneymanager.pages.transactions.AlreadyThere
import com.moneymanager.pages.transactions.Choices
import com.moneymanager.pages.transactions.FieldAt
import com.moneymanager.pages.transactions.FormAccount
import com.moneymanager.pages.transactions.FormDetail
import com.moneymanager.pages.transactions.FormProblems
import com.moneymanager.pages.transactions.OpenForm
import com.moneymanager.pages.transactions.PaymentForm
import com.moneymanager.pages.transactions.Side
import com.moneymanager.pages.transactions.TransactionPages
import com.moneymanager.pages.transactions.carried
import com.moneymanager.pages.transactions.dated
import com.moneymanager.pages.transactions.withFee
import com.moneymanager.pages.transactions.withLine
import com.moneymanager.pages.transactions.withPart
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AppDialog
import com.moneymanager.screens.parts.DateInput
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.Form
import com.moneymanager.screens.parts.Notice
import com.moneymanager.screens.parts.Picker
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.TimeInput
import com.moneymanager.screens.parts.Words
import kotlinx.coroutines.launch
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
    val saves by pages.saves.state.collectAsState()
    // What was sent is kept only for a form that couldn't be saved, or was left to look at another payment.
    val kept = remember(transaction) { sent?.takeIf { it.left || (transaction ?: ADDING) in saves.refused } }
    // What is typed stays, whatever is saved meanwhile. What it wasn't typed into follows the payment.
    var opened by remember(transaction) { mutableStateOf(kept?.open) }
    val typed = remember(transaction) { mutableStateOf(kept?.form ?: PaymentForm()) }
    var says by remember(transaction) { mutableStateOf(emptyList<String>()) }
    val result by read(pages, transaction) { pages.openForm(transaction, today) to pages.choices() }
    ReadContent(result) { [open, choices] ->
        LaunchedEffect(open) {
            val before = opened
            if (open == null) return@LaunchedEffect
            if (before == null) {
                typed.value = open.form
                opened = open
            } else if (transaction != null) {
                val now = carried(before, typed.value, open, choices)
                typed.value = now.form
                opened = now.open
                if (now.says.isNotEmpty()) says = now.says
            }
        }
        val shown = opened
        val gone = shown != null && open == null
        val title = title(transaction, typed.value.takeIf { shown != null })
        if (shown == null) {
            DetailPage(title, back = back) { if (open == null) item { Words("This payment is gone") } }
        } else {
            DetailPage(title, back = back) {
                if (gone) item { Words("This payment is gone, so it can't be saved", color = Theme.colours.wrong) }
                if (says.isNotEmpty()) item { Notice("It changed while this was open. ${says.joinToString(". ")}.") }
                item { Fields(pages, shown, typed, choices, today, gone, onSend) }
            }
        }
    }
}

private fun title(
    transaction: Long?,
    form: PaymentForm?,
): String {
    val what = if (form?.exchange == true) "exchange" else "payment"
    return if (transaction == null) "Add ${if (form?.exchange == true) "an" else "a"} $what" else "Change the $what"
}

@Composable
private fun PaneScope.Fields(
    pages: TransactionPages,
    open: OpenForm,
    typed: MutableState<PaymentForm>,
    choices: Choices,
    today: LocalDate,
    gone: Boolean,
    onSend: (Sent) -> Unit,
) {
    var form by typed
    var problems by remember { mutableStateOf(FormProblems()) }
    var asked by remember { mutableStateOf<AccountScope?>(null) }
    val scope = rememberCoroutineScope()

    fun symbol(asset: Long): String =
        choices.assets
            .firstOrNull { it.id == asset }
            ?.symbol
            .orEmpty()

    fun saved(everywhere: AccountScope? = null) {
        onSend(Sent(open, form))
        pages.save(open, form, today, everywhere)
        close()
    }

    fun send() {
        problems = pages.problems(open, form, today, ::symbol)
        if (!problems.none) return
        scope.launch {
            val question = pages.accountScope(open, form)
            if (question == null) saved() else asked = question
        }
    }
    asked?.let { question ->
        ScopeDialog(
            question,
            onThis = {
                asked = null
                saved()
            },
            onAll = {
                asked = null
                saved(question)
            },
            onFile = { source ->
                asked = null
                open(SourceRef(source))
            },
            onCancel = { asked = null },
        )
    }
    val adding = open.transaction == null
    Form(PageAction(if (adding) "Add" else "Save", enabled = !gone, run = ::send, writes = true), onCancel = { close() }) {
        val change = { changed: PaymentForm -> form = changed }
        Amounts(open, form, choices, problems, today, change)
        problems.whole?.let { if (!form.more) Words(it, color = Theme.colours.wrong) }
        if (!form.dated) {
            SaidUnder(open, form, FieldAt.Date(), change)
            DateInput(form.date, { form = form.copy(date = it) }, today)
            TimeInput(form.time, { form = form.copy(time = it) })
            problems.date?.let { Words(it, color = Theme.colours.wrong) }
        }
        TextInput(form.description, { form = form.copy(description = it) }, "Description", error = problems.description)
        SaidUnder(open, form, FieldAt.Description, change)
        CategoryPicker(form.category, choices) { form = form.copy(category = it) }
        // A new payment to someone takes the category that the last one to them was given.
        val payee = (form.to as? FormAccount.Known)?.id
        LaunchedEffect(payee) {
            if (adding && payee != null && form.category == null) {
                val suggested = pages.suggestedCategory(payee)
                if (form.category == null) form = form.copy(category = suggested)
            }
        }
        if (adding) {
            SamePayment(pages, form, today) { found ->
                onSend(Sent(open, form, left = true))
                open(TransactionRef(found))
            }
        }
        Details(form.details) { form = form.copy(details = it) }
        AddMore(open, form, change)
    }
}

/** What turns the form of two accounts into the one of more, and what an amount was made of. */
@Composable
private fun AddMore(
    open: OpenForm,
    form: PaymentForm,
    onChange: (PaymentForm) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Words("Add", style = Theme.type.small, color = Theme.colours.quiet)
        if (!form.more) {
            TextAction(PageAction("Another account") { onChange(form.copy(more = true).withLine(Side.RECEIVED)) })
        }
        TextAction(PageAction("A fee") { onChange(form.withFee()) })
        if (!form.more &&
            form.received
                .firstOrNull()
                ?.parts
                .isNullOrEmpty()
        ) {
            TextAction(PageAction("What it was made of") { onChange(form.withPart()) })
        }
        TextAction(PageAction("A detail") { onChange(form.copy(details = form.details + FormDetail("", ""))) })
        // What a source says was an exchange stays one; what a person typed can be taken back.
        if (!form.exchange) {
            TextAction(PageAction("It is an exchange") { onChange(form.copy(more = true, exchange = true)) })
        } else if (open.transaction == null) {
            TextAction(PageAction("It is a payment") { onChange(form.copy(exchange = false)) })
        }
    }
}

/** What the source says under a field that a person changed, and the way back to it. */
@Composable
internal fun SaidUnder(
    open: OpenForm,
    form: PaymentForm,
    at: FieldAt,
    onChange: (PaymentForm) -> Unit,
) {
    open.corrections.filter { it.at == at && it.offeredOn(form) }.forEach { correction ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(correction.says, style = Theme.type.small, color = Theme.colours.quiet)
            TextAction(PageAction("Put back") { onChange(correction.putBack(form)) })
        }
    }
}

@Composable
private fun SamePayment(
    pages: TransactionPages,
    form: PaymentForm,
    today: LocalDate,
    onSee: (Long) -> Unit,
) {
    var found by remember { mutableStateOf(emptyList<AlreadyThere>()) }
    LaunchedEffect(form.date, form.from, form.to, form.amount, form.asset, form.more) {
        found = pages.alreadyThere(form, today)
    }
    found.forEach { same -> Notice(same.words, action = PageAction("See it") { onSee(same.transaction) }) }
}

@Composable
private fun ScopeDialog(
    question: AccountScope,
    onThis: () -> Unit,
    onAll: () -> Unit,
    onFile: (Long) -> Unit,
    onCancel: () -> Unit,
) {
    val statement = question.statement
    AppDialog(
        "How far does this go?",
        onDismiss = onCancel,
        buttons = {
            TextAction(PageAction("Cancel", run = onCancel))
            if (statement != null) {
                TextAction(PageAction("Open the file") { onFile(statement.source) })
            } else {
                TextAction(PageAction("All ${question.count} that say ${question.old.name}", run = onAll, writes = true))
            }
            TextAction(PageAction("Only this payment", run = onThis, writes = true))
        },
    ) {
        if (statement != null) {
            Words("${question.old.name}'s own statement, ${statement.name}, lists this payment.")
            Words("If the whole file was for another account, change that at the file.")
        } else {
            Words("${question.old.name} becomes ${question.new.name}.")
        }
    }
}

@Composable
internal fun AccountPicker(
    label: String,
    chosen: FormAccount?,
    accounts: List<AccountChoice>,
    error: String?,
    onChoose: (FormAccount) -> Unit,
    modifier: Modifier = Modifier,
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
        modifier,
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
}
