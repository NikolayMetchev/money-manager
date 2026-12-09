package com.moneymanager.builtin

import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.csvstrategy.AccountFromRulesMapping
import com.moneymanager.domain.model.csvstrategy.FieldMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountIdentifier
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.Extraction
import com.moneymanager.domain.model.rules.FeeRule
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr

// Shorthand for the rules the built-in strategies declare. It only builds config: everything here is
// plain StrategyRule data, editable like any user-written rule.

/** A rule doing [actions] when every one of [conditions] holds, [name] saying what it's for. */
internal fun rule(
    vararg actions: RuleAction,
    conditions: List<Condition> = emptyList(),
    name: String? = null,
): StrategyRule = StrategyRule(name = name, conditions = conditions, actions = actions.toList())

/** [field]'s account is named by the strategy's rules; new accounts go under [defaultCategoryId]. */
internal fun accountFromRules(
    field: TransferField,
    defaultCategoryId: Long = Category.UNCATEGORIZED_ID,
): Pair<TransferField, FieldMapping> = field to AccountFromRulesMapping(field, defaultCategoryId)

/** [namings], in order, as candidates for [side] when every one of [conditions] holds. */
internal fun accounts(
    side: AccountSide,
    vararg namings: AccountNaming,
    conditions: List<Condition> = emptyList(),
): StrategyRule = StrategyRule.accounts(side, namings.toList(), conditions)

/** A naming that reads [column] (see [AccountNaming]), or the first non-blank of it and [fallbacks]. */
internal fun naming(
    column: String,
    vararg fallbacks: String,
    pattern: String? = null,
    name: String = AccountNaming.VALUE_PLACEHOLDER,
    trim: Boolean = false,
    fallbackName: String? = null,
    extraction: Extraction? = null,
    attributeTypeName: String? = null,
    identifiedBy: AccountIdentifier? = null,
    person: Boolean = false,
    personName: String? = null,
    unidentified: Boolean = false,
): AccountNaming =
    AccountNaming(
        value = ValueExpr.of(column, *fallbacks, extraction = extraction),
        trim = trim,
        pattern = pattern,
        name = name,
        fallbackName = fallbackName,
        attributeTypeName = attributeTypeName,
        identifiedBy = identifiedBy,
        person = person,
        personName = personName,
        unidentified = unidentified,
    )

/** A naming of the fixed account [name], applying to every row (it reads [column], which every row has). */
internal fun fixedNaming(
    column: String,
    name: String,
    unidentified: Boolean = false,
): AccountNaming = naming(column, pattern = "^", name = name, unidentified = unidentified)

/**
 * The record is itself a fee when [column] matches [pattern]: its whole [amountColumn] is the fee, so it books to the fee
 * account of the record's own account, the one fees charged on other records go to too.
 */
internal fun wholeFeeWhen(
    amountColumn: String,
    column: String,
    pattern: String,
): StrategyRule =
    fee(
        FeeRule(amount = ValueExpr.of(amountColumn), includedInAmount = true),
        conditions = listOf(Condition(column, ConditionOp.MATCHES, pattern)),
    )

/**
 * The built-in counterparty [name] (e.g. "ATM"): every record naming it consolidates into one account. It
 * reads [column], which every record has, only so that the naming applies.
 */
internal fun builtInNaming(
    column: String,
    name: String,
): AccountNaming = AccountNaming(value = ValueExpr.of(column), name = name, builtIn = true)

/**
 * Tags the row with [column]'s value as a [typeName] attribute. With an [extraction] the attribute is the
 * extracted value, and only a value the extraction's pattern matches is tagged; with a [label] as well,
 * the attribute is that label instead. An identifying ([unique]) attribute is always the whole value.
 */
internal fun attribute(
    column: String,
    typeName: String,
    unique: Boolean = false,
    extraction: Extraction? = null,
    label: String? = null,
    conditions: List<Condition> = emptyList(),
): StrategyRule {
    val extracting = extraction?.takeUnless { unique }
    val guard =
        extracting?.let { listOf(Condition(column, ConditionOp.NOT_BLANK), Condition(column, ConditionOp.MATCHES, it.pattern)) }.orEmpty()
    val value =
        if (extracting != null && label != null) {
            RuleValue.constant(label)
        } else {
            RuleValue.Read(ValueExpr.of(column, extraction = extracting))
        }
    return rule(RuleAction.Attribute(typeName, value, unique), conditions = conditions + guard)
}

/** Excludes a row whose [column] matches [pattern], with [reason]. */
internal fun excludeWhen(
    column: String,
    pattern: String,
    reason: String,
    conditions: List<Condition> = emptyList(),
): StrategyRule =
    rule(
        RuleAction.Exclude(RuleValue.constant(reason)),
        conditions = conditions + listOf(Condition(column, ConditionOp.NOT_BLANK), Condition(column, ConditionOp.MATCHES, pattern)),
    )

/** The row's money comes into the statement account when every one of [conditions] holds. */
internal fun incomingWhen(vararg conditions: Condition): StrategyRule =
    rule(RuleAction.SetDirection(incoming = true), conditions = conditions.toList())

/** The row's money comes into the statement account when [amountColumn] is positive. */
internal fun incomingWhenPositive(amountColumn: String): StrategyRule = incomingWhen(Condition(amountColumn, ConditionOp.POSITIVE))

/**
 * The record reports [column] as what its own account holds once it has happened, from the time in [atColumn] (the
 * record's own time when null), when every one of [conditions] holds.
 */
internal fun balance(
    column: String,
    atColumn: String? = null,
    conditions: List<Condition> = emptyList(),
): StrategyRule =
    rule(
        RuleAction.Balance(ValueExpr.of(column), at = atColumn?.let { ValueExpr.of(it) }),
        conditions = conditions,
        name = "Statement balance",
    )

/** The row carries [fee] when every one of [conditions] holds. */
internal fun fee(
    fee: FeeRule,
    conditions: List<Condition> = emptyList(),
): StrategyRule = rule(RuleAction.Fee(fee), conditions = conditions)

/**
 * The direction [field] gives: in when it is one of [incomingValues] (comma-separated), out for any other
 * value. An item missing [field] although it moved money ([amountField] isn't zero) is skipped: its
 * direction is unknown, and guessing a debit would be wrong half the time.
 */
internal fun directionFromField(
    field: String,
    incomingValues: String,
    amountField: String,
): List<StrategyRule> =
    listOf(
        incomingWhen(Condition(field, ConditionOp.IN, incomingValues)),
        rule(RuleAction.SetDirection(incoming = false), conditions = listOf(Condition(field, ConditionOp.EXISTS))),
    ) +
        listOf(ConditionOp.POSITIVE, ConditionOp.NEGATIVE).map { sign ->
            rule(RuleAction.Skip, conditions = listOf(Condition(field, ConditionOp.MISSING), Condition(amountField, sign)))
        }

/** The record is declined (imported, but excluded from balances) when [condition] holds, [reasonField]'s value its reason. */
internal fun declinedWhen(
    condition: Condition,
    reasonField: String = condition.path,
): StrategyRule = rule(RuleAction.Exclude(RuleValue.read(reasonField)), conditions = listOf(condition))

/** Skips every record that fails one of [conditions], so only records meeting them all are imported. */
internal fun onlyWhen(vararg conditions: Condition): List<StrategyRule> =
    conditions.map { condition -> rule(RuleAction.Skip, conditions = listOf(condition.negated())) }

private fun Condition.negated(): Condition =
    when (op) {
        ConditionOp.EQUALS -> copy(op = ConditionOp.NOT_EQUALS)
        ConditionOp.IN -> copy(op = ConditionOp.NOT_IN)
        else -> error("No negation for $op")
    }

/** Money comes in when [amountField] isn't negative, and goes out when it is. */
internal fun directionFromSign(amountField: String): List<StrategyRule> =
    listOf(
        rule(RuleAction.SetDirection(incoming = false), conditions = listOf(Condition(amountField, ConditionOp.NEGATIVE))),
        rule(RuleAction.SetDirection(incoming = true)),
    )

/**
 * The counterparty is the account [name]. It reads [column], which every record has, only so that the
 * naming applies.
 */
internal fun counterparty(
    column: String,
    name: String,
): StrategyRule = accounts(AccountSide.COUNTERPARTY, fixedNaming(column, name))

/**
 * The record's id is [fields]' values joined by "-", for a record with no id of its own. A record missing
 * any of them is skipped, as it can't be told apart from another.
 */
internal fun compositeId(vararg fields: String): List<StrategyRule> =
    fields.map { rule(RuleAction.Skip, conditions = listOf(Condition(it, ConditionOp.MISSING))) } +
        rule(RuleAction.ExternalId(RuleValue.constant(fields.joinToString("-") { "{$it}" })))

/** A trade buys when [field] is one of [buyValues] (comma-separated), and sells for any other value. */
internal fun tradeSideFrom(
    field: String,
    buyValues: String,
): List<StrategyRule> =
    listOf(
        rule(RuleAction.TradeSide(buy = true), conditions = listOf(Condition(field, ConditionOp.IN, buyValues))),
        rule(RuleAction.TradeSide(buy = false), conditions = listOf(Condition(field, ConditionOp.EXISTS))),
    )

/** Every trade of the endpoint buys ([buy]) or sells its base asset. */
internal fun tradeSide(buy: Boolean): StrategyRule = rule(RuleAction.TradeSide(buy))
