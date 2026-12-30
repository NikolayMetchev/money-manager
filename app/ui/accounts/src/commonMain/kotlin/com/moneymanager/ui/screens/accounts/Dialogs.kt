package com.moneymanager.ui.screens.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.AboutLine
import com.moneymanager.presenter.accounts.AccountPage
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.Choice
import com.moneymanager.presenter.accounts.Choices
import com.moneymanager.presenter.accounts.FactKind
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.accounts.PatternExamples
import com.moneymanager.presenter.accounts.examples
import com.moneymanager.presenter.accounts.holder
import com.moneymanager.presenter.accounts.move
import com.moneymanager.presenter.accounts.reviewOwner
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.ui.components.AmountInput
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.DateInput
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.Picker
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** A picker of one of [all]; [chosen] is what is picked. */
@Composable
internal fun ChoicePicker(
    label: String,
    all: List<Choice>,
    chosen: Choice?,
    onChosen: (Choice?) -> Unit,
    none: String? = null,
) {
    Picker(
        label,
        chosen?.name ?: none.orEmpty(),
        { query ->
            PickerRows(
                all
                    .filter { it.name.contains(query, ignoreCase = true) }
                    .map { choice -> PickerRow(choice.name, choice.told) { onChosen(choice) } },
                listOfNotNull(none?.let { PickerRow(it) { onChosen(null) } }),
            )
        },
    )
}

@Composable
internal fun PaneScope.AccountDialog(
    pages: AccountsPages,
    page: AccountPage,
    dialog: Dialog,
    asking: Asking,
    runs: Runs,
    onClose: () -> Unit,
) {
    val result by read(pages, dialog) { pages.choices() }
    val choices = (result as? PageRead.Ready)?.value ?: return
    val run by runs.state.collectAsState()
    val canReview = run !is RunState.Working

    fun prepareOwnerReport(
        name: String,
        fact: TypedFact,
    ) {
        onClose()
        runs.review("Add $name as an owner of ${page.title}") { pages.reviewOwner(page.account, fact) }
    }

    fun submit(request: suspend () -> SaveOutcome<Preview>) {
        onClose()
        asking.ask(request = request)
    }
    when (dialog) {
        Dialog.RENAME -> {
            RenameDialog(page, onClose) { name -> submit { pages.rename(page.account, name) } }
        }

        Dialog.OWNER -> {
            OwnerDialog(choices, canReview, onClose, ::prepareOwnerReport)
        }

        Dialog.WORTH -> {
            WorthDialog(pages, page, choices, onClose, ::submit)
        }

        Dialog.ADD_FACT -> {
            AddFactDialog(pages, page, choices, canReview, ::prepareOwnerReport, onClose, ::submit)
        }
    }
}

@Composable
private fun RenameDialog(
    page: AccountPage,
    onClose: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember { mutableStateOf(page.title) }
    AppDialog("Rename", onDismiss = onClose) {
        Form(PageAction("Rename", name.isNotBlank() && name.trim() != page.title, writes = true) { onRename(name) }, onClose) {
            TextInput(name, { name = it }, "Name")
        }
    }
}

@Composable
private fun OwnerDialog(
    choices: Choices,
    ready: Boolean,
    onClose: () -> Unit,
    onOwner: (String, TypedFact) -> Unit,
) {
    var person by remember { mutableStateOf<Choice?>(null) }
    var newName by remember { mutableStateOf("") }
    val fact = person?.let { TypedFact.Owner(it.id) } ?: newName.trim().takeIf { it.isNotEmpty() }?.let(TypedFact::NewOwner)
    AppDialog("Whose is it?", onDismiss = onClose) {
        Form(
            PageAction("Prepare report", ready && fact != null, writes = true) {
                fact?.let { onOwner(person?.name ?: newName.trim(), it) }
            },
            onClose,
        ) {
            ChoicePicker("Person", choices.people, person, { person = it }, none = "Somebody new")
            if (person == null) TextInput(newName, { newName = it }, "Name of a new person")
        }
    }
}

@Composable
private fun WorthDialog(
    pages: AccountsPages,
    page: AccountPage,
    choices: Choices,
    onClose: () -> Unit,
    submit: (suspend () -> SaveOutcome<Preview>) -> Unit,
) {
    val today = remember { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    var asset by remember { mutableStateOf(choices.assets.firstOrNull { it.name == page.assets.firstOrNull()?.symbol }) }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    val value = (typedAmount(amount) as? TypedAmount.Amount)?.value
    val on = if (date.isBlank()) today else typedDate(date, today)
    val chosen = asset
    AppDialog("What is it worth?", onDismiss = onClose) {
        Form(
            PageAction("Save", value != null && on != null && chosen != null, writes = true) {
                if (value != null && on != null && chosen != null) submit { pages.typeWorth(page.account, chosen.id, value, on) }
            },
            onClose,
        ) {
            ChoicePicker("Of what", choices.assets, asset, { asset = it })
            AmountInput(amount, { amount = it }, asset?.name.orEmpty(), label = "Worth")
            DateInput(date, { date = it }, today, label = "On (today if empty)", latest = today)
        }
    }
}

@Composable
private fun PaneScope.AddFactDialog(
    pages: AccountsPages,
    page: AccountPage,
    choices: Choices,
    canReview: Boolean,
    reviewOwner: (String, TypedFact) -> Unit,
    onClose: () -> Unit,
    submit: (suspend () -> SaveOutcome<Preview>) -> Unit,
) {
    var kind by remember { mutableStateOf(FactKind.NAME) }
    var fields by remember(kind) { mutableStateOf(List(kind.fields.size) { "" }) }
    var choice by remember(kind) { mutableStateOf<Choice?>(null) }
    val through = kind == FactKind.THROUGH
    val typed = if (kind == FactKind.PATTERN || through) fields.first().trim() else ""
    val examples by read(pages, typed, through) { pages.examples(page.account, typed, through) }
    val shown = (examples as? PageRead.Ready)?.value?.takeIf { typed.isNotEmpty() } ?: PatternExamples()
    val account = page.account
    val request = kind.request(pages, account, fields, choice)
    val owner = kind == FactKind.OWNER
    AppDialog("Add to ${page.title}", onDismiss = onClose) {
        val number = request?.number.takeIf { kind == FactKind.BANK || kind == FactKind.IBAN }
        val held by read(pages, number) { number?.let { pages.holder(account, it) } }
        val holder = (held as? PageRead.Ready)?.value?.takeIf { number != null }
        val ready = request != null && holder == null && shown.problem == null
        Form(
            PageAction(if (owner) "Prepare report" else "Add", ready && (!owner || canReview), writes = true) {
                if (owner) {
                    val name = choice?.name ?: fields.first().trim()
                    val fact = choice?.let { TypedFact.Owner(it.id) } ?: TypedFact.NewOwner(name)
                    reviewOwner(name, fact)
                } else {
                    request?.save?.let(submit)
                }
            },
            onClose,
        ) {
            Picker(
                "What",
                kind.label,
                { query ->
                    PickerRows(
                        FactKind.entries
                            .filter { it.label.contains(query, ignoreCase = true) }
                            .map { option -> PickerRow(option.label) { kind = option } },
                    )
                },
            )
            if (kind.choiceLabel.isNotEmpty()) {
                ChoicePicker(
                    kind.choiceLabel,
                    kind.choices(choices, account),
                    choice,
                    { choice = it },
                    none = "Somebody new".takeIf { kind == FactKind.OWNER },
                )
            }
            if (choice == null) {
                kind.fields.forEachIndexed { index, field ->
                    TextInput(
                        fields[index],
                        { value -> fields = fields.toMutableList().also { it[index] = value } },
                        field.label,
                        placeholder = field.placeholder,
                        hint = field.hint,
                    )
                }
            }
            PatternShown(shown)
            if (holder != null && number != null) {
                Words("${holder.name} has this number. Move it here, or merge the two?")
                TextAction(
                    PageAction("Move it here", writes = true) { submit { pages.move(holder.id, account, number) } },
                )
                TextAction(
                    PageAction("Merge the two", writes = true) {
                        onClose()
                        open(MergeRef(account, holder.id))
                    },
                )
            }
        }
    }
}

/** Gives a name or a number to another account, with every payment that says it. */
@Composable
internal fun PaneScope.MoveDialog(
    pages: AccountsPages,
    page: AccountPage,
    line: AboutLine,
    asking: Asking,
    onClose: () -> Unit,
) {
    val result by read(pages, "move") { pages.choices() }
    val choices = (result as? PageRead.Ready)?.value ?: return
    var to by remember { mutableStateOf<Choice?>(null) }
    val fact = line.move ?: return
    // The name alone, or the number as About writes it.
    val what = (fact as? TypedFact.Name)?.name ?: line.value
    AppDialog("Move $what", onDismiss = onClose) {
        Form(
            PageAction("Move", to != null, writes = true) {
                val chosen = to ?: return@PageAction
                onClose()
                asking.ask { pages.move(page.account, chosen.id, fact) }
            },
            onClose,
        ) {
            Words("Always, when it says $what, it is the account:")
            ChoicePicker("Account", choices.accounts.filter { it.id != page.account }, to, { to = it })
        }
    }
}

/** What a pattern does, under the field while it is typed. */
@Composable
private fun PatternShown(examples: PatternExamples) {
    examples.problem?.let { Words(it) }
    examples.lines.forEach { Remark(it) }
    if (examples.more > 0) Remark("and ${examples.more} more")
}
