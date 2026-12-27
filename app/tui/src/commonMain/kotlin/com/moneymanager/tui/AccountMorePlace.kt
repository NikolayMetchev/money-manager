package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.ui.TextStyle
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.About
import com.moneymanager.presenter.accounts.AboutLine
import com.moneymanager.presenter.accounts.AccountPage
import com.moneymanager.presenter.accounts.Choice
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.accounts.OrderChoice
import com.moneymanager.presenter.accounts.OrderRef
import com.moneymanager.presenter.accounts.Payment
import com.moneymanager.presenter.accounts.Payments
import com.moneymanager.presenter.accounts.Remedy
import com.moneymanager.presenter.accounts.ThroughRef
import com.moneymanager.presenter.accounts.UnidentifiedRef
import com.moneymanager.presenter.accounts.examples
import com.moneymanager.presenter.accounts.holder
import com.moneymanager.presenter.accounts.move
import com.moneymanager.presenter.accounts.removeTyped
import com.moneymanager.presenter.accounts.through
import com.moneymanager.presenter.accounts.unexplained
import com.moneymanager.presenter.core.AccountQuestionsRef
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.transactions.AddPaymentRef

internal data class AboutRef(
    val account: Long,
) : PageRef

internal data class OrdersRef(
    val account: Long,
) : PageRef

/** How many orders are shown at first, and how many more each time. */
private const val ORDERS = 50

/** What can be done with [account], read when asked for: the page may not have read the last save yet. */
internal fun PlaceScope.openAccountMenu(account: Long) = act { pages.accounts.account(account)?.let(::accountMenu) }

private fun PlaceScope.accountMenu(page: AccountPage) {
    val pages = pages.accounts
    val account = page.account

    fun merge(with: Long) = session.open(MergeRef(account, with))
    val remedies =
        page.verdict.flatMap { said ->
            said.remedies.map { remedy ->
                when (remedy) {
                    is Remedy.Merge -> {
                        PageAction("Merge with the one that could be it", writes = true) { merge(remedy.with) }
                    }

                    is Remedy.NotSame -> {
                        PageAction("They are two", writes = true) { saving { pages.notSame(account, remedy.other) } }
                    }

                    Remedy.SayWhose -> {
                        PageAction("Say whose it is", writes = true) { addOwner(account) }
                    }

                    is Remedy.SeeCheck -> {
                        PageAction("See where the balance differs") {
                            session.open(BalanceCheckRef(account, remedy.name, remedy.asset))
                        }
                    }

                    is Remedy.AddOpening -> {
                        PageAction("Add the opening balance", writes = true) { session.open(AddPaymentRef(remedy.form)) }
                    }

                    is Remedy.RemoveOpening -> {
                        PageAction("Remove the opening balance", writes = true) {
                            saving { pages.removeTyped(remedy.source) }
                        }
                    }

                    Remedy.SeeToDo -> {
                        PageAction("See in To do") { session.open(AccountQuestionsRef(account)) }
                    }
                }
            }
        }
    menu(
        page.title,
        remedies +
            listOfNotNull(
                PageAction("Rename", writes = true) { ask("Name", page.title) { saving { pages.rename(account, it) } } },
                PageAction("About: what is known and who says it") { session.open(AboutRef(account)) },
                PageAction("Add to it", writes = true) { addFact(account) },
                PageAction("Merge with another", writes = true) { session.open(MergeRef(account)) },
                PageAction("Delete", writes = true) { saving({ session.back() }) { pages.delete(listOf(account)) } }
                    .takeIf { page.deletable },
                PageAction("Say what it is worth", writes = true) { worth(page) }.takeIf { page.ours && page.assets.isNotEmpty() },
                PageAction("Orders (${page.orders})") { session.open(OrdersRef(account)) }.takeIf { page.orders > 0 },
                PageAction("What goes through it") { session.open(ThroughRef(account)) },
            ),
    )
}

private fun PlaceScope.addOwner(account: Long) =
    act {
        val choices = pages.accounts.choices()
        pickOrType("Owner", choices.people.map { it.name }, "Somebody new") { name ->
            val known = choices.people.firstOrNull { it.name == name }
            val fact = known?.let { TypedFact.Owner(it.id) } ?: TypedFact.NewOwner(name)
            saving { pages.accounts.addFact(account, fact) }
        }
    }

private fun PlaceScope.worth(page: AccountPage) {
    pickOne("Asset", page.assets.map { it to it.symbol }, null) { asset ->
        act {
            val choices = pages.accounts.choices()
            val id = choices.assets.firstOrNull { it.name == asset.symbol }?.id ?: return@act
            val typed = prompter.text("Worth in ${asset.symbol}", "") ?: return@act
            val amount = (typedAmount(typed) as? TypedAmount.Amount)?.value ?: error("Not an amount")
            val on = prompter.text("On (YYYY-MM-DD)", pages.currentDay().toString()) ?: return@act
            val day = typedDate(on, pages.currentDay()) ?: error("Not a date")
            settle(pages.accounts.typeWorth(page.account, id, amount, day))
        }
    }
}

/** What can be added to an account, by the words for its choice. */
private enum class Kind(
    val label: String,
) {
    NAME("Another name"),
    BANK("Sort code and account number"),
    IBAN("IBAN"),
    CARD("Last four digits of a card"),
    NUMBER("Account number"),
    OWNER("Owner"),
    FEES("Where fees go"),
    LOCATION("Location"),
    PATTERN("Any name like"),
    INSTITUTION("What an institution calls it"),
    THROUGH("Money goes through it"),
    DETAIL("Detail"),
}

private fun PlaceScope.addFact(account: Long) =
    pickOne("Add", Kind.entries.map { it to it.label }, null) { kind ->
        val accounts = pages.accounts
        act {
            suspend fun typed(label: String): String? = prompter.text(label, "")?.trim()?.takeIf { it.isNotEmpty() }

            suspend fun fact(fact: TypedFact) = settle(accounts.addFact(account, fact))

            suspend fun number(identifier: AccountIdentifier) {
                val number = TypedFact.AccountId(identifier)
                val holder = accounts.holder(account, number)
                if (holder == null) {
                    fact(number)
                } else if (prompter.confirm("${holder.name} has it. Move it here", default = false)) {
                    settle(accounts.move(holder.id, account, number))
                }
            }
            when (kind) {
                Kind.NAME -> {
                    typed("Another name")?.let { fact(TypedFact.Name(it)) }
                }

                Kind.BANK -> {
                    val sort = typed("Sort code") ?: return@act
                    val number = typed("Account number") ?: return@act
                    val roll = prompter.text("Roll number, or nothing", "").orEmpty()
                    number(AccountIdentifier.BankAccount(sort, number, roll.trim()))
                }

                Kind.IBAN -> {
                    typed("IBAN")?.let { number(AccountIdentifier.Iban(it)) }
                }

                Kind.CARD -> {
                    typed("Last four digits")?.let { number(AccountIdentifier.CardLastFour(it)) }
                }

                Kind.NUMBER -> {
                    val scheme = typed("Kind of number") ?: return@act
                    val number = typed("The number") ?: return@act
                    number(AccountIdentifier.AccountNumber(scheme, number))
                }

                Kind.OWNER -> {
                    addOwner(account)
                }

                Kind.FEES -> {
                    chooseFor("Fees go to", accounts.others(account)) { saving { accounts.set(account, Setting.FeeAccount(it.id)) } }
                }

                Kind.LOCATION -> {
                    val choices = accounts.choices()
                    chooseFor("Location", choices.locations) { saving { accounts.set(account, Setting.Location(it.id)) } }
                }

                Kind.PATTERN -> {
                    addPattern(account, typed("Any name like (a pattern)") ?: return@act)
                }

                Kind.INSTITUTION -> {
                    val institution = typed("Institution") ?: return@act
                    val name = typed("What it calls it") ?: return@act
                    settle(accounts.addInstitutionName(account, institution, name))
                }

                Kind.THROUGH -> {
                    typed("How its statements write it (a pattern)")?.let { fact(TypedFact.Through(it)) }
                }

                Kind.DETAIL -> {
                    val name = typed("Detail") ?: return@act
                    val value = typed("Value") ?: return@act
                    settle(accounts.set(account, Setting.Detail(name, value)))
                }
            }
        }
    }

private suspend fun PlaceScope.addPattern(
    account: Long,
    pattern: String,
) {
    val accounts = pages.accounts
    val examples = accounts.examples(account, pattern, through = false)
    val says =
        examples.problem
            ?: (examples.lines + listOfNotNull(examples.more.takeIf { it > 0 }?.let { "and $it more" })).joinToString("; ")
    if (examples.problem != null) {
        prompter.error(says)
    } else if (prompter.confirm("It fits: ${says.ifEmpty { "nothing yet" }}. Save it", default = true)) {
        settle(accounts.addPattern(account, pattern))
    }
}

private fun PlaceScope.chooseFor(
    title: String,
    choices: List<Choice>,
    apply: (Choice) -> Unit,
) = pickOne(title, choices.map { it to listOf(it.name, it.told).filter(String::isNotEmpty).joinToString(" ") }, null, apply = apply)

@Composable
internal fun AboutPlace(
    scope: PlaceScope,
    ref: AboutRef,
) {
    val accounts = scope.pages.accounts
    val read = read(scope.pages.ledger, ref) { accounts.about(ref.account) }
    val about: About? = read.value

    fun choose(line: AboutLine) {
        val opens = line.opens
        val move = line.move
        scope.menu(
            line.value,
            listOfNotNull(
                opens?.let { PageAction("Open it") { scope.session.open(it) } },
                line.removal?.let { removal ->
                    PageAction("Remove it", writes = true) { scope.saving { accounts.remove(ref.account, removal) } }
                },
                move?.let { fact ->
                    PageAction("Move it to another account", writes = true) {
                        scope.act {
                            scope.chooseFor("Move to", accounts.others(ref.account)) { to ->
                                scope.saving { accounts.move(ref.account, to.id, fact) }
                            }
                        }
                    }
                },
            ),
        )
    }

    val lines =
        if (about == null) {
            waitingLines(read)
        } else {
            buildList {
                about.sections.forEach { section ->
                    add(heading(section.title))
                    section.lines.forEachIndexed { index, line ->
                        val left = listOf(line.value, line.says).filter(String::isNotEmpty).joinToString(" · ")
                        add(Line(columns("  $left", "", scope.width), key = "${section.title} $index", open = { choose(line) }))
                    }
                }
            }
        }
    Page(listOf(heading("About ${about?.name.orEmpty()}")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

internal class MergeState {
    var other by mutableStateOf<Long?>(null)
    var name by mutableStateOf<String?>(null)
}

@Composable
internal fun MergePlace(
    scope: PlaceScope,
    ref: MergeRef,
) {
    val accounts = scope.pages.accounts
    val state = scope.session.cursor(ref)
    val merge = scope.session.mergeStates.getOrPut(ref) { MergeState() }
    val other = merge.other ?: ref.with
    val read = read(scope.pages.ledger, ref, other) { other?.let { accounts.merging(ref.account, it) } to accounts.others(ref.account) }
    val merging = read.value?.first
    val lines =
        if (read.value == null) {
            waitingLines(read)
        } else {
            buildList {
                val others = read.value.second
                add(
                    Line("Merge with: ${others.firstOrNull { it.id == other }?.name ?: "choose"}", key = "with", open = {
                        scope.chooseFor("Merge with", others) {
                            merge.other = it.id
                            merge.name = null
                        }
                    }),
                )
                if (merging != null) {
                    add(note("${merging.other.name} becomes part of ${merging.survivor.name}"))
                    val name = merge.name ?: merging.survivor.name
                    add(scope.field("Name", name) { merge.name = it })
                    offer(scope, "Merge") {
                        scope.saving({ scope.session.back() }) { accounts.merge(merging.survivor, merging.other, name) }
                    }
                }
            }
        }
    Page(listOf(heading("Merge two accounts")), lines, state, scope.width, scope.height)
}

internal class OrdersState {
    var choice by mutableStateOf(OrderChoice.entries.first())
    var count by mutableStateOf(ORDERS)
}

@Composable
internal fun OrdersPlace(
    scope: PlaceScope,
    ref: OrdersRef,
) {
    val state = scope.session.ordersStates.getOrPut(ref) { OrdersState() }
    val read =
        read(scope.pages.ledger, ref, state.choice, state.count) { scope.pages.accounts.orders(ref.account, state.choice, state.count) }
    val orders = read.value
    val lines =
        if (orders == null) {
            waitingLines(read)
        } else {
            buildList {
                add(
                    scope.choiceField("Show", state.choice.label, OrderChoice.entries.map { it to it.label }, state.choice) {
                        state.choice = it
                    },
                )
                orders.forEach { row ->
                    val left = listOf(row.placed, row.what, row.limit, row.filled).filter(String::isNotEmpty).joinToString(" · ")
                    add(Line(columns(left, row.state, scope.width), key = row.order, open = { scope.session.open(OrderRef(row.order)) }))
                }
                if (orders.size >= state.count) {
                    add(Line("Show more", key = "more", open = { state.count += ORDERS }))
                }
                if (orders.isEmpty()) add(note("No orders"))
            }
        }
    Page(listOf(heading("Orders")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun OrderPlace(
    scope: PlaceScope,
    ref: OrderRef,
) {
    val read = read(scope.pages.ledger, ref) { scope.pages.accounts.order(ref.order) }
    val page = read.value
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            buildList {
                page.facts.forEach { add(Line(it)) }
                page.filled.forEach { add(Line(it)) }
                if (page.onlyTrades) add(note("Only its trades are known"))
                add(heading("Trades"))
                page.trades.forEachIndexed { index, trade ->
                    val right = trade.amounts.joinToString("  ")
                    add(
                        Line(columns("${trade.date}  ${trade.fee}", right, scope.width), key = index, open = {
                            scope.session.openTransaction(trade.transaction)
                        }),
                    )
                }
                page.history.forEach { add(note(it)) }
            }
        }
    Page(listOf(heading(page?.title ?: "Order")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun ThroughPlace(
    scope: PlaceScope,
    ref: ThroughRef,
) {
    val read = read(scope.pages.ledger, ref) { scope.pages.accounts.through(ref.account) }
    val page = read.value
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            page.lines.mapIndexed { index, line ->
                Line(
                    columns("${line.day}  ${line.name}", line.amounts.joinToString("  "), scope.width),
                    key = index,
                    style = if (line.struck) TextStyle.Dim else TextStyle.Unspecified,
                    open = { scope.session.openTransaction(line.transaction) },
                )
            } + listOfNotNull(note("Nothing goes through it").takeIf { page.lines.isEmpty() })
        }
    Page(
        listOf(heading(columns(page?.title ?: "Through", page?.let { "${it.count}" }.orEmpty(), scope.width))),
        lines,
        scope.session.cursor(ref),
        scope.width,
        scope.height,
    )
}

/** The payments on an account that isn't known, and what would say whose they are. */
@Composable
internal fun UnidentifiedPlace(
    scope: PlaceScope,
    ref: UnidentifiedRef,
) {
    val accounts = scope.pages.accounts
    val read = read(scope.pages.ledger, ref) { accounts.unexplained(ref.name) to accounts.unidentified(ref.name) }
    val value = read.value
    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            val [explained, payments] = value
            buildList {
                if (explained.came.isNotEmpty()) add(Line(columns("Came in", explained.came.joinToString("  "), scope.width)))
                if (explained.went.isNotEmpty()) add(Line(columns("Went out", explained.went.joinToString("  "), scope.width)))
                add(heading("By what is missing"))
                explained.groups.forEachIndexed { index, group ->
                    add(
                        Line(
                            columns("  ${group.title}", "${group.payments}", scope.width),
                            key = "group $index",
                            open = group.question?.let { { scope.session.open(it) } },
                        ),
                    )
                }
                add(heading("Payments"))
                addAll(scope.paymentLines(payments))
            }
        }
    Page(
        listOf(
            heading(
                columns(
                    ref.name,
                    value
                        ?.first
                        ?.payments
                        ?.toString()
                        .orEmpty(),
                    scope.width,
                ),
            ),
        ),
        lines,
        scope.session.cursor(ref),
        scope.width,
        scope.height,
    )
}

private fun PlaceScope.paymentLines(payments: Payments): List<Line> =
    payments.lines.filterIsInstance<Payment>().map { payment ->
        Line(
            columns("  ${payment.day} ${payment.month} ${payment.name}", payment.amounts.joinToString("  "), width),
            key = payment.key,
            open = { session.openTransaction(payment.transaction) },
        )
    }

/** Asks for a new account: a name, and whose it is. */
internal fun PlaceScope.addAccount() =
    act {
        val name = prompter.text("Name of the account", "")?.trim()?.takeIf { it.isNotEmpty() } ?: return@act
        val choices = pages.accounts.choices()
        pickOrType("Owner", listOf("Nobody") + choices.people.map { it.name }, "Somebody new") { owner ->
            val known = choices.people.firstOrNull { it.name == owner }
            saving { pages.accounts.add(name, known?.id, if (known == null && owner != "Nobody") owner else "") }
        }
    }
