package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.OrderPart
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.sum
import com.moneymanager.domain.model.rules.text

// What the exchange's API and its exports say alike: the same trade or order from either is read the same way.

internal const val CRYPTO_COM_EXCHANGE_ACCOUNT = "Crypto.com Exchange"

internal const val CRYPTO_COM_TRADE_ID = "Crypto.com trade id"

internal const val CRYPTO_COM_ORDER_NUMBER = "Crypto.com order number"

private fun cryptoComCode(
    read: String,
    vararg cases: Pair<String, String>,
): AssetPart =
    AssetPart(
        ids =
            mapOf(
                "Crypto.com asset code" to
                    Value.Cases(read = text(read), cases = cases.map { [matches, gives] -> Case(matches, text(gives)) }),
            ),
    )

/** The asset [code] names. The exchange's dollars are `USD` in a pair, and `USD_Stable_Coin` where it names them alone. */
internal fun cryptoComAsset(code: String): AssetPart = cryptoComCode(code, "^USD_Stable_Coin$" to "USD", "^(.+)$" to "$1")

/** What a trade or an order says, as templates of the fields of its source. */
internal class CryptoComTrade(
    val id: String,
    val order: String,
    val time: Value,
    val side: String,
    val pair: String,
    val quantity: String,
    val price: String,
    /** Signed either way. */
    val fee: String,
    val feeAsset: String,
)

internal class CryptoComOrder(
    val number: String,
    val placed: Value,
    val side: String,
    val pair: String,
    val status: String,
    val quantity: String,
    val limit: String?,
    val attributes: Map<String, String>,
)

/** A fee in the pair's first asset, or in its second. */
private const val FEE_IN_BASE = """^([^_]+)_\S+ \1$"""
private const val FEE_IN_QUOTE = """^[^_]+_(\S+) \1(?:_Stable_Coin)?$"""

/** One trade: what was bought and what was paid, the fee off the side in its asset, and the fee itself. */
internal fun cryptoComTradeRules(trade: CryptoComTrade): List<Rule> {
    // What the exchange took, which it signs either way: it comes off the side of the trade in its asset.
    val feePaid = Value.Cases(read = text(trade.fee), cases = listOf(Case(matches = "^-?(.+)$", gives = text("-$1"))))
    val buys = Condition(value = text(trade.side), matches = "(?i)^buy$")
    val sells = Condition(value = text(trade.side), matches = "(?i)^sell$")

    fun feeIs(where: String) = Condition(value = text("${trade.pair} ${trade.feeAsset}"), matches = where)

    fun base(sign: String): Value = text("$sign${trade.quantity}")

    fun quote(sign: String): Value = Value.Product(product = listOf(text("$sign${trade.quantity}"), text(trade.price)))

    fun side(
        name: String,
        line: String,
        amount: Value,
        vararg conditions: Condition,
    ) = Rule(
        name = name,
        conditions = conditions.toList(),
        then = Then(lines = mapOf(line to LinePart(amount = sum(amount, feePaid)))),
    )
    return listOf(
        Rule(
            then =
                Then(
                    time = trade.time,
                    description = text("${trade.side} ${trade.pair}"),
                    identifiers = mapOf(CRYPTO_COM_TRADE_ID to text(trade.id)),
                    fillOf = mapOf(CRYPTO_COM_ORDER_NUMBER to text(trade.order)),
                    lines =
                        mapOf(
                            "base" to
                                LinePart(
                                    standing = LineIs.OWN,
                                    account = named(CRYPTO_COM_EXCHANGE_ACCOUNT),
                                    exchanged = true,
                                    asset = cryptoComCode(trade.pair, "^([^_]+)_" to "$1"),
                                ),
                            "quote" to
                                LinePart(
                                    standing = LineIs.OWN,
                                    account = named(CRYPTO_COM_EXCHANGE_ACCOUNT),
                                    exchanged = true,
                                    asset = cryptoComCode(trade.pair, "_([^_]+)$" to "$1"),
                                ),
                        ),
                ),
        ),
        side("A purchase paying its fee in what it buys", "base", base(""), buys, feeIs(FEE_IN_BASE)),
        side("A purchase paying its fee in what it pays with", "quote", quote("-"), buys, feeIs(FEE_IN_QUOTE)),
        side("A sale paying its fee in what it sells", "base", base("-"), sells, feeIs(FEE_IN_BASE)),
        side("A sale paying its fee in what it receives", "quote", quote(""), sells, feeIs(FEE_IN_QUOTE)),
        Rule(
            name = "A purchase",
            conditions = listOf(buys),
            then = Then(lines = mapOf("base" to LinePart(amount = base("")), "quote" to LinePart(amount = quote("-")))),
        ),
        Rule(
            name = "A sale",
            then = Then(lines = mapOf("base" to LinePart(amount = base("-")), "quote" to LinePart(amount = quote("")))),
        ),
        Rule(
            name = "The exchange's fee, whichever way it signs it",
            conditions = listOf(Condition(value = text(trade.fee), matches = "^-?[0.]*$", not = true)),
            then =
                Then(
                    lines =
                        mapOf(
                            "fee" to
                                LinePart(
                                    standing = LineIs.FEE,
                                    feeOf = "base",
                                    asset = cryptoComAsset(trade.feeAsset),
                                    amount = cryptoComUnsigned(trade.fee),
                                ),
                        ),
                ),
        ),
    )
}

/** An amount without its sign: what goes to the fee account. */
internal fun cryptoComUnsigned(amount: String): Value =
    Value.Cases(read = text(amount), cases = listOf(Case(matches = "^-?(.+)$", gives = text("$1"))))

internal fun cryptoComOrderRule(order: CryptoComOrder): Rule =
    Rule(
        then =
            Then(
                attributes = order.attributes.mapValues { [_, field] -> text(field) },
                order =
                    OrderPart(
                        number = mapOf(CRYPTO_COM_ORDER_NUMBER to text(order.number)),
                        account = AccountPart(name = text(CRYPTO_COM_EXCHANGE_ACCOUNT)),
                        placed = order.placed,
                        side =
                            Value.Cases(
                                read = text(order.side),
                                cases =
                                    listOf(
                                        Case(matches = "(?i)^buy$", gives = text("buy")),
                                        Case(matches = "(?i)^sell$", gives = text("sell")),
                                    ),
                            ),
                        asset = cryptoComCode(order.pair, "^([^_]+)_" to "$1"),
                        against = cryptoComCode(order.pair, "_([^_]+)$" to "$1"),
                        state =
                            Value.Cases(
                                read = text(order.status),
                                cases =
                                    listOf(
                                        Case(matches = "^(NEW|PENDING|ACTIVE)$", gives = text("open")),
                                        Case(matches = "^FILLED$", gives = text("filled")),
                                        Case(matches = "^REJECTED$", gives = text("rejected")),
                                        Case(matches = "^(CANCELED|EXPIRED)$", gives = text("cancelled")),
                                    ),
                            ),
                        quantity = text(order.quantity),
                        limit = order.limit?.let(::text),
                    ),
            ),
    )
