package com.moneymanager.ui.screens.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.AboutLine
import com.moneymanager.presenter.accounts.AccountPage
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.Choice
import com.moneymanager.presenter.accounts.Choices
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.accounts.PatternExamples
import com.moneymanager.presenter.accounts.examples
import com.moneymanager.presenter.accounts.holder
import com.moneymanager.presenter.accounts.move
import com.moneymanager.presenter.parts.Outcome
import com.moneymanager.presenter.parts.PageAction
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
    onClose: () -> Unit,
) {
    val result by read(pages, dialog) { pages.choices() }
    val choices = (result as? PageRead.Ready)?.value ?: return

    fun submit(request: suspend () -> Outcome) {
        onClose()
        asking.ask(request = request)
    }
    when (dialog) {
        Dialog.RENAME -> {
            RenameDialog(page, onClose) { name -> submit { pages.rename(page.account, name) } }
        }

        Dialog.OWNER -> {
            OwnerDialog(choices, onClose) { fact -> submit { pages.addFact(page.account, fact) } }
        }

        Dialog.WORTH -> {
            WorthDialog(pages, page, choices, onClose, ::submit)
        }

        Dialog.ADD_FACT -> {
            AddFactDialog(pages, page, choices, onClose, ::submit)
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
    onClose: () -> Unit,
    onOwner: (TypedFact) -> Unit,
) {
    var person by remember { mutableStateOf<Choice?>(null) }
    var newName by remember { mutableStateOf("") }
    val fact = person?.let { TypedFact.Owner(it.id) } ?: newName.trim().takeIf { it.isNotEmpty() }?.let(TypedFact::NewOwner)
    AppDialog("Whose is it?", onDismiss = onClose) {
        Form(PageAction("Save", fact != null, writes = true) { fact?.let(onOwner) }, onClose) {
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
    submit: (suspend () -> Outcome) -> Unit,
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
    onClose: () -> Unit,
    submit: (suspend () -> Outcome) -> Unit,
) {
    var kind by remember { mutableStateOf(FactKind.NAME) }
    var first by remember(kind) { mutableStateOf("") }
    var second by remember(kind) { mutableStateOf("") }
    var third by remember(kind) { mutableStateOf("") }
    var choice by remember(kind) { mutableStateOf<Choice?>(null) }
    val through = kind == FactKind.THROUGH
    val typed = first.trim().takeIf { kind == FactKind.PATTERN || through }.orEmpty()
    val examples by read(pages, typed, through) { pages.examples(page.account, typed, through) }
    val shown = (examples as? PageRead.Ready)?.value?.takeIf { typed.isNotEmpty() } ?: PatternExamples()
    val account = page.account
    val one = first.trim()
    val two = second.trim()

    fun fact(fact: TypedFact): suspend () -> Outcome = { pages.addFact(account, fact) }

    fun number(identifier: AccountIdentifier) = fact(TypedFact.AccountId(identifier))
    val request: (suspend () -> Outcome)? =
        when (kind) {
            FactKind.NAME -> {
                one.takeIf { it.isNotEmpty() }?.let { fact(TypedFact.Name(it)) }
            }

            FactKind.BANK -> {
                if (one.isEmpty() || two.isEmpty() || third.isBlank()) {
                    null
                } else {
                    number(AccountIdentifier.BankAccount(one, two, third.trim()))
                }
            }

            FactKind.IBAN -> {
                one.takeIf { it.isNotEmpty() }?.let { number(AccountIdentifier.Iban(it)) }
            }

            FactKind.CARD -> {
                one.takeIf { it.isNotEmpty() }?.let { number(AccountIdentifier.CardLastFour(it)) }
            }

            FactKind.NUMBER -> {
                if (one.isEmpty() || two.isEmpty()) null else number(AccountIdentifier.AccountNumber(one, two))
            }

            FactKind.OWNER -> {
                choice?.let { fact(TypedFact.Owner(it.id)) } ?: one.takeIf { it.isNotEmpty() }?.let { fact(TypedFact.NewOwner(it)) }
            }

            FactKind.FEES -> {
                choice?.let { chosen -> suspend { pages.set(account, Setting.FeeAccount(chosen.id)) } }
            }

            FactKind.LOCATION -> {
                choice?.let { chosen -> suspend { pages.set(account, Setting.Location(chosen.id)) } }
            }

            FactKind.PATTERN -> {
                one.takeIf { it.isNotEmpty() }?.let { pattern -> suspend { pages.addPattern(account, pattern) } }
            }

            FactKind.INSTITUTION -> {
                if (one.isEmpty() || two.isEmpty()) null else suspend { pages.addInstitutionName(account, one, two) }
            }

            FactKind.THROUGH -> {
                one.takeIf { it.isNotEmpty() }?.let { fact(TypedFact.Through(it)) }
            }

            FactKind.DETAIL -> {
                if (one.isEmpty() || two.isEmpty()) null else suspend { pages.set(account, Setting.Detail(one, two)) }
            }
        }
    AppDialog("Add to ${page.title}", onDismiss = onClose) {
        val number =
            when (kind) {
                FactKind.BANK -> {
                    AccountIdentifier.BankAccount(one, two, third.trim()).takeIf {
                        one.isNotEmpty() && two.isNotEmpty() && third.isNotBlank()
                    }
                }

                FactKind.IBAN -> {
                    AccountIdentifier.Iban(one).takeIf { one.isNotEmpty() }
                }

                else -> {
                    null
                }
            }
        val held by read(pages, number) { number?.let { pages.holder(account, TypedFact.AccountId(it)) } }
        val holder = (held as? PageRead.Ready)?.value?.takeIf { number != null }
        val ready = request != null && holder == null && shown.problem == null
        Form(PageAction("Add", ready, writes = true) { request?.let(submit) }, onClose) {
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
            when (kind) {
                FactKind.NAME -> {
                    TextInput(first, { first = it }, "Name")
                }

                FactKind.BANK -> {
                    TextInput(first, { first = it }, "Country code", placeholder = "GB")
                    TextInput(second, { second = it }, "Sort code")
                    TextInput(third, { third = it }, "Account number")
                }

                FactKind.IBAN -> {
                    TextInput(first, { first = it }, "IBAN")
                }

                FactKind.CARD -> {
                    TextInput(first, { first = it }, "Last four digits")
                }

                FactKind.NUMBER -> {
                    TextInput(first, { first = it }, "Country code", placeholder = "GB")
                    TextInput(second, { second = it }, "Account number")
                }

                FactKind.OWNER -> {
                    ChoicePicker("Person", choices.people, choice, { choice = it }, none = "Somebody new")
                    if (choice == null) TextInput(first, { first = it }, "Name of a new person")
                }

                FactKind.FEES -> {
                    ChoicePicker("Account", choices.accounts.filter { it.id != account }, choice, { choice = it })
                }

                FactKind.LOCATION -> {
                    ChoicePicker("Location", choices.locations, choice, { choice = it })
                }

                FactKind.PATTERN -> {
                    TextInput(first, { first = it }, "Any name like", hint = "A pattern: it means this account")
                }

                FactKind.INSTITUTION -> {
                    TextInput(first, { first = it }, "Institution")
                    TextInput(second, { second = it }, "What it says")
                }

                FactKind.THROUGH -> {
                    TextInput(first, { first = it }, "When it says", hint = "Money goes through this account, to who is named")
                }

                FactKind.DETAIL -> {
                    TextInput(first, { first = it }, "What", placeholder = "Branch")
                    TextInput(second, { second = it }, "It is")
                }
            }
            PatternShown(shown)
            if (holder != null && number != null) {
                Words("${holder.name} has this number. Move it here, or merge the two?")
                TextAction(
                    PageAction("Move it here", writes = true) { submit { pages.move(holder.id, account, TypedFact.AccountId(number)) } },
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
