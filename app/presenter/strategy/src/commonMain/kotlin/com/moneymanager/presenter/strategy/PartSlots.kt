package com.moneymanager.presenter.strategy

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.BankPart
import com.moneymanager.domain.model.rules.FigurePart
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.OrderPart
import com.moneymanager.domain.model.rules.PeriodPart
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value

private val STANDINGS =
    mapOf(
        LineIs.OWN to "This account",
        LineIs.CLAIMED to "The other side",
        LineIs.FEE to "A fee",
        LineIs.BALANCE to "A balance",
        LineIs.WORTH to "What it is worth",
        LineIs.TOTAL to "A total",
    )

private const val CHOSEN_ACCOUNT = "chosen when the file is added"
private const val DESCRIBED_ACCOUNT = "what the source says"

/** The lines whose account a person can choose: those of the source's own account. */
private val OWN_ACCOUNT = setOf(LineIs.OWN, LineIs.BALANCE, LineIs.WORTH, null)

private val PERIOD_DAY: Value = Value.Time(EMPTY_VALUE, listOf("dd/MM/yyyy"))

private fun period() = PeriodPart(PERIOD_DAY, PERIOD_DAY)

internal fun totalLine() =
    LinePart(LineIs.TOTAL, amount = EMPTY_VALUE, figures = listOf(FigurePart(EMPTY_VALUE, EMPTY_VALUE)), period = period())

/** A value that may or may not be said, and what saying it or taking it away gives. */
private class Field<P>(
    val key: String,
    val label: String,
    val value: Value?,
    val with: (Value?) -> P,
    val kind: ValueKind = ValueKind.TEXT,
    val starts: Value = EMPTY_VALUE,
) {
    fun slot(
        prefix: String,
        who: String,
        then: (P) -> Then,
    ): Slot? =
        value?.let { said ->
            Slot.Values("$prefix.$key", "$who: $label", said, { then(with(it)) }, kind)
        }

    fun addition(then: (P) -> Then): Addition? =
        if (value == null) Addition(label.replaceFirstChar { it.uppercase() }) { then(with(starts)) } else null
}

private fun <P> List<Field<P>>.slots(
    prefix: String,
    who: String,
    then: (P) -> Then,
): List<Slot> = mapNotNull { it.slot(prefix, who, then) }

private fun <P> List<Field<P>>.additions(then: (P) -> Then): List<Addition> = mapNotNull { it.addition(then) }

private fun assetFields(asset: AssetPart) =
    listOf(
        Field("currency", "currency", asset.currency, { asset.copy(currency = it) }),
        Field("ticker", "ticker", asset.ticker, { asset.copy(ticker = it) }),
        Field("asset", "asset's name", asset.name, { asset.copy(name = it) }),
    )

private fun assetSlots(
    prefix: String,
    who: String,
    asset: AssetPart,
    change: (AssetPart?) -> Then,
): List<Slot> {
    fun then(part: AssetPart) = change(part.takeUnless { it == AssetPart() })
    return assetFields(asset).slots(prefix, who, ::then) +
        namedSlots("$prefix.ids", "$who: asset's id", asset.ids, { then(asset) }) { then(asset.copy(ids = it)) } +
        namedSlots("$prefix.sharedIds", "$who: asset's id that others share", asset.sharedIds, { then(asset) }) {
            then(asset.copy(sharedIds = it))
        }
}

private fun assetAdditions(
    asset: AssetPart,
    change: (AssetPart?) -> Then,
): List<Addition> =
    assetFields(asset).additions { change(it) } +
        listOf(
            Addition("Asset's id at the provider") {
                change(asset.copy(ids = asset.ids + (unused("asset id", asset.ids.keys) to EMPTY_VALUE)))
            },
            Addition("Asset's id that others share") {
                change(asset.copy(sharedIds = asset.sharedIds + (unused("asset id", asset.sharedIds.keys) to EMPTY_VALUE)))
            },
        )

private fun accountFields(account: AccountPart) =
    listOf(
        Field("name", "name", account.name, { account.copy(name = it) }),
        Field("iban", "IBAN", account.iban, { account.copy(iban = it) }),
        Field("card", "last four of the card", account.cardLastFour, { account.copy(cardLastFour = it) }),
    )

/** What a source says about an account. [change] is given null once nothing is said. */
internal fun accountSlots(
    prefix: String,
    who: String,
    account: AccountPart,
    change: (AccountPart?) -> Then,
): List<Slot> {
    fun then(part: AccountPart) = change(part.takeUnless { it == AccountPart() })
    return buildList {
        addAll(accountFields(account).slots(prefix, who, ::then))
        account.bank?.let { bank ->
            fun with(part: BankPart?) = then(account.copy(bank = part))
            add(
                Slot
                    .Values("$prefix.bank.country", "$who: bank's country", bank.country, {
                        with(
                            it?.let { c ->
                                bank.copy(country = c)
                            },
                        )
                    }),
            )
            bank.code?.let { code -> add(Slot.Values("$prefix.bank.code", "$who: bank's code", code, { with(bank.copy(code = it)) })) }
            add(Slot.Values("$prefix.bank.number", "$who: account number", bank.number, { with(it?.let { n -> bank.copy(number = n) }) }))
        }
        addAll(namedSlots("$prefix.ids", "$who: provider's id", account.ids, { then(account) }) { then(account.copy(ids = it)) })
        addAll(
            namedSlots("$prefix.sharedIds", "$who: id that several accounts share", account.sharedIds, { then(account) }) {
                then(account.copy(sharedIds = it))
            },
        )
        account.owner?.let { owner ->
            addAll(personSlots("$prefix.owner", "$who: owner", owner) { then(account.copy(owner = it)) })
        }
        account.through.forEachIndexed { index, pattern ->
            add(
                Slot.Plain("$prefix.through.$index", "$who: others write that money goes through it as", pattern) { text ->
                    val changed =
                        if (text == null) {
                            account.through.filterIndexed { at, _ -> at != index }
                        } else {
                            account.through.mapIndexed { at, old -> if (at == index) text else old }
                        }
                    then(account.copy(through = changed))
                },
            )
        }
    }
}

internal fun accountAdditions(
    account: AccountPart,
    ownAccount: Boolean,
    change: (AccountPart?) -> Then,
): List<Addition> =
    buildList {
        addAll(accountFields(account).additions { change(it) })
        if (account.bank == null) {
            add(Addition("Bank and number") { change(account.copy(bank = BankPart(Value.Text("GB"), EMPTY_VALUE, EMPTY_VALUE))) })
        } else if (account.bank?.code == null) {
            add(Addition("Bank's code") { change(account.copy(bank = account.bank?.copy(code = EMPTY_VALUE))) })
        }
        add(Addition("Provider's id") { change(account.copy(ids = account.ids + (unused("id", account.ids.keys) to EMPTY_VALUE))) })
        add(
            Addition("An id that several accounts share") {
                change(account.copy(sharedIds = account.sharedIds + (unused("id", account.sharedIds.keys) to EMPTY_VALUE)))
            },
        )
        val owner = account.owner
        if (owner == null) {
            add(Addition("Owner") { change(account.copy(owner = PersonPart(name = EMPTY_VALUE))) })
        } else {
            addAll(personAdditions("Owner", owner) { change(account.copy(owner = it)) })
        }
        // Only the source's own account says how others write of it.
        if (ownAccount) {
            add(
                Addition("How others write that money goes through it") { change(account.copy(through = account.through + "")) },
            )
        }
    }

internal fun personSlots(
    prefix: String,
    who: String,
    person: PersonPart,
    change: (PersonPart?) -> Then,
): List<Slot> {
    fun then(part: PersonPart) = change(part.takeUnless { it == PersonPart() })
    return listOfNotNull(
        person.name?.let { value -> Slot.Values("$prefix.name", "$who: name", value, { then(person.copy(name = it)) }) },
    ) + namedSlots("$prefix.ids", "$who: id", person.ids, { then(person) }) { then(person.copy(ids = it)) }
}

internal fun personAdditions(
    who: String,
    person: PersonPart,
    change: (PersonPart?) -> Then,
): List<Addition> =
    listOfNotNull(
        if (person.name == null) Addition("$who's name") { change(person.copy(name = EMPTY_VALUE)) } else null,
        Addition("$who's id") { change(person.copy(ids = person.ids + (unused("id", person.ids.keys) to EMPTY_VALUE))) },
    )

internal fun Then.orderBlock(order: OrderPart): Block {
    fun change(part: OrderPart?) = copy(order = part)
    val fields =
        listOf(
            Field("placed", "when it was placed", order.placed, { order.copy(placed = it) }, ValueKind.TIME, PERIOD_DAY),
            Field("side", "side, buy or sell", order.side, { order.copy(side = it) }),
            Field("state", "state", order.state, { order.copy(state = it) }),
            Field("quantity", "quantity", order.quantity, { order.copy(quantity = it) }, ValueKind.AMOUNT),
            Field(
                "quantityAgainst",
                "quantity of the other asset",
                order.quantityAgainst,
                { order.copy(quantityAgainst = it) },
                ValueKind.AMOUNT,
            ),
            Field("limit", "limit", order.limit, { order.copy(limit = it) }, ValueKind.AMOUNT),
        )
    val account = order.account
    val slots =
        buildList {
            addAll(
                namedSlots("order.number", "Order: number, by its type", order.number, { this@orderBlock }) {
                    change(order.copy(number = it))
                },
            )
            account?.let { part -> addAll(accountSlots("order.account", "Order's account", part) { change(order.copy(account = it)) }) }
            order.asset?.let { asset -> addAll(assetSlots("order.asset", "Order", asset) { change(order.copy(asset = it)) }) }
            order.against?.let { asset -> addAll(assetSlots("order.against", "Paid in", asset) { change(order.copy(against = it)) }) }
            addAll(fields.slots("order", "Order", ::change))
        }
    val more =
        buildList {
            addAll(fields.additions(::change))
            if (account == null) {
                add(Addition("Account") { change(order.copy(account = AccountPart(name = EMPTY_VALUE))) })
            } else {
                addAll(accountAdditions(account, false) { change(order.copy(account = it)) })
            }
            if (order.asset == null) add(Addition("Asset") { change(order.copy(asset = AssetPart(ticker = EMPTY_VALUE))) })
            if (order.against ==
                null
            ) {
                add(Addition("Asset it is paid in") { change(order.copy(against = AssetPart(currency = EMPTY_VALUE))) })
            }
        }
    return Block("order", "An order", slots, more, removed = change(null))
}

/** What a line of [name] says, with what else it can hold. */
internal fun Then.lineBlock(
    name: String,
    line: LinePart,
): Block {
    fun changed(part: LinePart?): Then = copy(lines = if (part == null || part == LinePart()) lines - name else lines + (name to part))
    val standing = line.standing?.let { STANDINGS.getValue(it) }
    val who = standing ?: "Line $name"
    val prefix = "lines.$name"
    val account = (line.account as? LineAccountPart.Described)?.account
    val others = (lines.keys - name).toList()

    fun described(part: AccountPart?) = changed(line.copy(account = part?.let { LineAccountPart.Described(it) }))

    fun asset(part: AssetPart?) = changed(line.copy(asset = part))
    val fields =
        listOf(
            Field(
                "amount",
                "amount",
                line.amount,
                { line.copy(amount = it) },
                if (line.standing in setOf(LineIs.BALANCE, LineIs.WORTH, LineIs.TOTAL)) ValueKind.AMOUNT else ValueKind.MOVED,
            ),
            Field("description", "description", line.description, { line.copy(description = it) }),
            Field("at", "when it held", line.at, { line.copy(at = it) }, ValueKind.TIME, PERIOD_DAY),
        )
    val slots =
        buildList {
            add(
                Slot.Choice("$prefix.is", "Line $name is", STANDINGS.values.toList(), standing) { chosen ->
                    changed(line.copy(standing = STANDINGS.entries.firstOrNull { it.value == chosen }?.key))
                },
            )
            val choice = line.account == LineAccountPart.Chosen || (account != null && line.standing in OWN_ACCOUNT)
            if (choice) {
                val chosen = if (account == null) CHOSEN_ACCOUNT else DESCRIBED_ACCOUNT
                add(
                    Slot.Choice("$prefix.account", "$who: account", listOf(CHOSEN_ACCOUNT, DESCRIBED_ACCOUNT), chosen) { picked ->
                        when (picked) {
                            null -> changed(line.copy(account = null))
                            chosen -> this@lineBlock
                            CHOSEN_ACCOUNT -> changed(line.copy(account = LineAccountPart.Chosen))
                            else -> described(AccountPart(name = EMPTY_VALUE))
                        }
                    },
                )
            }
            account?.let { addAll(accountSlots("$prefix.account", who, it, ::described)) }
            line.asset?.let { addAll(assetSlots(prefix, who, it, ::asset)) }
            addAll(fields.slots(prefix, who) { changed(it) })
            line.feeOf?.let { charged ->
                add(lineChoice("$prefix.feeOf", "$who: charged to line", others, charged) { changed(line.copy(feeOf = it)) })
            }
            line.partOf?.let { whole ->
                add(lineChoice("$prefix.partOf", "$who: part of line", others, whole) { changed(line.copy(partOf = it)) })
            }
            line.exchanged?.let { ticked ->
                add(Slot.Flag("$prefix.exchanged", "$who: one side of a trade", ticked) { changed(line.copy(exchanged = it)) })
            }
            addAll(figureSlots(prefix, who, line, ::changed))
            line.period?.let { period -> addAll(periodSlots(prefix, who, period) { changed(line.copy(period = it)) }) }
        }
    val more =
        buildList {
            addAll(fields.additions { changed(it) })
            when {
                line.account == null -> {
                    if (line.standing in OWN_ACCOUNT) {
                        add(Addition("Account") { changed(line.copy(account = LineAccountPart.Chosen)) })
                    } else {
                        add(Addition("Account") { described(AccountPart(name = EMPTY_VALUE)) })
                    }
                }

                account != null -> {
                    addAll(accountAdditions(account, line.standing in OWN_ACCOUNT, ::described))
                }
            }
            addAll(assetAdditions(line.asset ?: AssetPart(), ::asset))
            if (line.feeOf == null && line.standing in setOf(LineIs.FEE, null)) {
                add(Addition("Whose fee it is") { changed(line.copy(feeOf = others.firstOrNull() ?: "own")) })
            }
            if (line.partOf == null) add(Addition("Part of another line") { changed(line.copy(partOf = others.firstOrNull() ?: "own")) })
            if (line.exchanged == null) add(Addition("Exchanged") { changed(line.copy(exchanged = true)) })
            add(
                Addition("A figure it counts towards") {
                    changed(line.copy(figures = line.figures + FigurePart(EMPTY_VALUE, EMPTY_VALUE)))
                },
            )
            if (line.period == null && line.standing in setOf(LineIs.TOTAL, null)) {
                add(Addition("The period it covers") { changed(line.copy(period = period())) })
            }
        }
    return Block(prefix, who, slots, more, removed = changed(null), line = name)
}

private fun lineChoice(
    key: String,
    label: String,
    others: List<String>,
    chosen: String,
    change: (String?) -> Then,
) = Slot.Choice(key, label, (others + chosen).distinct(), chosen, change)

private fun figureSlots(
    prefix: String,
    who: String,
    line: LinePart,
    changed: (LinePart) -> Then,
): List<Slot> =
    line.figures.flatMapIndexed { index, figure ->
        // Without its subject or its name there is no figure.
        fun with(part: FigurePart?): Then =
            changed(
                line.copy(
                    figures =
                        if (part == null) {
                            line.figures.filterIndexed { at, _ -> at != index }
                        } else {
                            line.figures.mapIndexed { at, old -> if (at == index) part else old }
                        },
                ),
            )
        listOf(
            Slot
                .Values(
                    "$prefix.figures.$index.subject",
                    "$who: figure of",
                    figure.subject,
                    { with(it?.let { s -> figure.copy(subject = s) }) },
                ),
            Slot.Values("$prefix.figures.$index.figure", "$who: figure", figure.figure, { with(it?.let { f -> figure.copy(figure = f) }) }),
        )
    }

private fun periodSlots(
    prefix: String,
    who: String,
    period: PeriodPart,
    change: (PeriodPart?) -> Then,
): List<Slot> =
    listOf(
        Slot
            .Values(
                "$prefix.period.from",
                "$who: period from",
                period.from,
                { change(it?.let { f -> period.copy(from = f) }) },
                ValueKind.TIME,
            ),
        Slot.Values("$prefix.period.to", "$who: period to", period.to, { change(it?.let { t -> period.copy(to = t) }) }, ValueKind.TIME),
    )
