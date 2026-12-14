package com.moneymanager.apiimporter

import co.touchlab.kermit.Logger
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.apistrategy.ApiAmountFormat
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.model.apistrategy.ApiTransactionMappings
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.Record
import com.moneymanager.domain.model.rules.RuleEngine
import com.moneymanager.domain.model.rules.ValueExpr
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlin.math.absoluteValue

private val logger = Logger.withTag("ApiTransactionParsing")

internal fun parseTransactionsWithPath(
    json: String,
    strategy: ApiImportStrategy,
): List<ApiTransactionPageItem> =
    try {
        val mappings = strategy.config.bankFeedMappings()
        val engine = RuleEngine()
        responseItemsArray(
            json,
            strategy.config
                .bankFeed()
                .endpoint.responseArrayKey,
        )?.mapIndexedNotNull { index, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            val outcome = engine.evaluate(mappings.rules, JsonRecord(obj))
            if (outcome.skipped) return@mapIndexedNotNull null
            // Every value is read as the rules left the item, so a rewrite counts.
            val item = outcome.record
            val created =
                item.text(mappings.timestampField)?.let {
                    parseApiTimestamp(it, mappings.timestampFormat, mappings.timestampPattern)
                }
            val amount = parseAmount(item, mappings, outcome.incoming)
            val currency = item.text(mappings.currencyField)
            val foreignAmount = outcome.foreignAmount?.let { parseMagnitude(engine, item, it.amount, mappings.amountFormat) }
            val foreignCurrency = outcome.foreignAmount?.let { engine.resolve(it.currency, item) }?.takeIf { it.isNotBlank() }
            val foreignMovedAt =
                outcome.foreignAmount?.movedAt?.let { engine.resolve(it, item) }?.takeIf { it.isNotBlank() }?.let { raw ->
                    parseApiTimestamp(raw, mappings.timestampFormat, mappings.timestampPattern)
                        ?: error("Failed to parse the foreign amount's time: $raw")
                }
            val counterparty = outcome.namedAccountWithNaming(AccountSide.COUNTERPARTY, engine)
            val counterpartyName = counterparty?.first?.name?.ifBlank { null }
            val builtIn = counterparty?.second?.builtIn == true
            val counterpartyIdentifier =
                counterparty?.second?.identifiedBy?.let { identifiedBy ->
                    engine
                        .resolve(identifiedBy.value, item)
                        .filterNot(Char::isWhitespace)
                        .ifEmpty { null }
                        ?.let { identifiedBy.attributeTypeName to it }
                }
            val feeRule = outcome.fees.firstOrNull { engine.evaluator.carriesFee(it, item, currency) }
            val fee = feeRule?.let { parseMagnitude(engine, item, it.amount, mappings.amountFormat) }
            val feeCurrency = feeRule?.currency?.let { engine.resolve(it, item) }
            // A fee included in the amount that is all of it: the item is itself a fee, booked to the own account's fee account.
            val toFeeAccount =
                feeRule?.includedInAmount == true &&
                    fee != null &&
                    amount != null &&
                    (feeCurrency.isNullOrBlank() || feeCurrency.equals(currency, ignoreCase = true)) &&
                    fee.isMagnitudeOf(amount)
            val chargedFee = fee?.takeUnless { toFeeAccount }
            val feeDescription = feeRule?.description?.let { engine.resolve(it, item) }
            val balance = outcome.balance?.let { parseSigned(engine, item, it.amount, mappings.amountFormat) }
            val balanceCurrency =
                outcome.balance
                    ?.currency
                    ?.let { engine.resolve(it, item) }
                    ?.takeIf { it.isNotBlank() }
            val balanceAt =
                outcome.balance?.at?.let { engine.resolve(it, item) }?.takeIf { it.isNotBlank() }?.let { raw ->
                    parseApiTimestamp(raw, mappings.timestampFormat, mappings.timestampPattern)
                        ?: error("Failed to parse balance time: $raw")
                }
            if (created != null && amount != null && currency != null) {
                ApiTransactionPageItem(
                    amountMinorUnits = amount.minorUnits,
                    amountDecimalMajor = amount.decimalMajor,
                    amountSign = amount.sign,
                    created = created,
                    currencyCode = currency.uppercase(),
                    description = item.text(mappings.descriptionField).orEmpty(),
                    jsonPath =
                        arrayItemJsonPath(
                            strategy.config
                                .bankFeed()
                                .endpoint.responseArrayKey,
                            index,
                        ),
                    outcome = outcome,
                    counterpartyAccountName = counterpartyName.takeUnless { builtIn || toFeeAccount },
                    counterpartyIdentifier = counterpartyIdentifier.takeUnless { builtIn || toFeeAccount },
                    builtInCounterparty = counterpartyName.takeIf { builtIn && !toFeeAccount },
                    feeAccountCounterparty = toFeeAccount,
                    foreignAmount = foreignAmount,
                    foreignMovedAt = foreignMovedAt,
                    foreignCurrencyCode = foreignCurrency?.uppercase(),
                    feeRule = feeRule.takeUnless { toFeeAccount },
                    feeAmountMinorUnits = chargedFee?.minorUnits,
                    feeAmountDecimalMajor = chargedFee?.decimalMajor,
                    feeCurrencyCode = feeCurrency?.uppercase(),
                    feeDescription = feeDescription,
                    balance = balance,
                    balanceCurrencyCode = balanceCurrency?.uppercase(),
                    balanceAt = balanceAt,
                )
            } else {
                logger.e {
                    "Skipping API transaction at index $index: missing required fields " +
                        "(created=$created, amount=$amount, currency=$currency)"
                }
                null
            }
        }.orEmpty()
    } catch (e: SerializationException) {
        logger.e(e) { "Failed to parse transactions response for strategy '${strategy.name}'" }
        emptyList()
    }

/** Normalized amount: exactly one of [minorUnits]/[decimalMajor] is set; [sign] is the direction. */
internal data class ParsedAmount(
    val minorUnits: Long?,
    val decimalMajor: BigDecimal?,
    val sign: Int,
) {
    /** Whether this magnitude is the whole of [amount], whatever its sign. */
    fun isMagnitudeOf(amount: ParsedAmount): Boolean =
        if (minorUnits != null) {
            minorUnits == amount.minorUnits?.absoluteValue
        } else {
            decimalMajor != null && amount.decimalMajor?.let { decimalMajor.compareTo(it.abs()) == 0 } == true
        }
}

/**
 * Parses a transaction amount per the strategy's amount format. The sign is the direction the rules
 * claimed ([incoming]), else the amount's own; a zero amount has none.
 */
internal fun parseAmount(
    item: Record,
    mappings: ApiTransactionMappings,
    incoming: Boolean?,
): ParsedAmount? {
    val raw = item.text(mappings.amountField) ?: return null
    return when (mappings.amountFormat) {
        ApiAmountFormat.MINOR_UNITS_INTEGER -> {
            val value = raw.toLongOrNull() ?: return null
            ParsedAmount(minorUnits = value, decimalMajor = null, sign = resolveSign(value.compareTo(0L), incoming))
        }

        ApiAmountFormat.DECIMAL_MAJOR_UNITS -> {
            val decimal = runCatching { BigDecimal(raw) }.getOrNull() ?: return null
            ParsedAmount(minorUnits = null, decimalMajor = decimal.abs(), sign = resolveSign(decimal.compareTo(BigDecimal.ZERO), incoming))
        }
    }
}

/**
 * Parses the amount at [amount] per the strategy's [ApiAmountFormat], as a magnitude — for a fee (always
 * money out of the own account) or a foreign amount (whose direction is the settled amount's). Returns
 * null when the amount is absent, unparseable or zero.
 */
internal fun parseMagnitude(
    engine: RuleEngine,
    item: Record,
    amount: ValueExpr,
    amountFormat: ApiAmountFormat,
): ParsedAmount? {
    val raw = engine.resolve(amount, item).ifBlank { return null }
    return when (amountFormat) {
        ApiAmountFormat.MINOR_UNITS_INTEGER -> {
            val value = raw.toLongOrNull() ?: return null
            if (value == 0L) return null
            ParsedAmount(minorUnits = value.absoluteValue, decimalMajor = null, sign = 0)
        }

        ApiAmountFormat.DECIMAL_MAJOR_UNITS -> {
            val decimal = runCatching { BigDecimal(raw) }.getOrNull() ?: return null
            if (decimal.compareTo(BigDecimal.ZERO) == 0) return null
            ParsedAmount(minorUnits = null, decimalMajor = decimal.abs(), sign = 0)
        }
    }
}

/** Parses the amount at [amount] per the strategy's [ApiAmountFormat], keeping its sign (a balance can be overdrawn). */
internal fun parseSigned(
    engine: RuleEngine,
    item: Record,
    amount: ValueExpr,
    amountFormat: ApiAmountFormat,
): ParsedAmount? {
    val raw = engine.resolve(amount, item).ifBlank { return null }
    return when (amountFormat) {
        ApiAmountFormat.MINOR_UNITS_INTEGER -> {
            val value = raw.toLongOrNull() ?: return null
            ParsedAmount(minorUnits = value, decimalMajor = null, sign = value.compareTo(0L))
        }

        ApiAmountFormat.DECIMAL_MAJOR_UNITS -> {
            val decimal = runCatching { BigDecimal(raw) }.getOrNull() ?: return null
            ParsedAmount(minorUnits = null, decimalMajor = decimal, sign = decimal.compareTo(BigDecimal.ZERO))
        }
    }
}

/** The transaction sign (-1/0/1): [incoming] when the rules claimed a direction, else the amount's own. */
internal fun resolveSign(
    magnitudeComparison: Int,
    incoming: Boolean?,
): Int {
    val magnitudeSign = magnitudeComparison.coerceIn(-1, 1)
    return when {
        magnitudeSign == 0 -> 0
        incoming == null -> magnitudeSign
        incoming -> 1
        else -> -1
    }
}
