package com.moneymanager.sampledata

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.Source
import com.moneymanager.importengineapi.ImportOrderIntent
import com.moneymanager.importengineapi.ImportTradeIntent
import com.moneymanager.importengineapi.LocalOrderKey
import com.moneymanager.importengineapi.LocalTradeKey
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val PRICE_WHOLE_PART_UPPER_BOUND = 60_000
private const val PRICE_CENTS_LOWER_BOUND = 10
private const val PRICE_CENTS_UPPER_BOUND = 99

/**
 * Trades (the fills) and the exchange orders they belong to. Orders cover every shape the Orders UI
 * has to render: fully filled from several fills, partially filled, and unfilled (ACTIVE/CANCELED).
 */
internal fun buildTradesAndOrders(
    random: Random,
    size: DataSize,
    exchangeAccountIds: List<AccountId>,
    currencies: List<Currency>,
    cryptoAssets: List<CryptoAsset>,
    source: Source,
): Pair<List<ImportTradeIntent>, List<ImportOrderIntent>> {
    val quoteCurrency = currencies.firstOrNull { it.code == "USD" } ?: currencies.first()
    val startDate = Instant.parse("2020-01-01T00:00:00Z")
    val rangeMillis = Instant.parse("2025-12-31T00:00:00Z").toEpochMilliseconds() - startDate.toEpochMilliseconds()

    val trades = ArrayList<ImportTradeIntent>(size.tradeCount)
    val orders = ArrayList<ImportOrderIntent>()

    var tradeIndex = 0
    var orderIndex = 0
    while (tradeIndex < size.tradeCount) {
        val accountId = exchangeAccountIds.random(random)
        val asset = cryptoAssets.random(random)
        val createdAt = Instant.fromEpochMilliseconds(startDate.toEpochMilliseconds() + random.nextLong(rangeMillis))
        val buy = random.nextBoolean()
        val fillCount = minOf(random.nextInt(1, 4), size.tradeCount - tradeIndex)

        val fillKeys =
            List(fillCount) { fill ->
                val key = LocalTradeKey("trade-${tradeIndex++}")
                val cryptoLeg = randomMoney(random, asset, 0, 2)
                val fiatLeg = randomMoney(random, quoteCurrency, 10, 5_000)
                trades.add(
                    ImportTradeIntent(
                        key = key,
                        source = source,
                        timestamp = createdAt.plus((fill + 1).minutes),
                        description =
                            if (buy) {
                                "Buy ${asset.code} fill ${fill + 1}"
                            } else {
                                "Sell ${asset.code} fill ${fill + 1}"
                            },
                        fromAccountId = accountId,
                        toAccountId = accountId,
                        fromAmount = if (buy) fiatLeg else cryptoLeg,
                        toAmount = if (buy) cryptoLeg else fiatLeg,
                    ),
                )
                key
            }

        val limit = orderIndex % 2 == 0
        val partial = orderIndex % 5 == 0
        orders.add(
            ImportOrderIntent(
                key = LocalOrderKey("order-$orderIndex"),
                source = source,
                accountId = accountId,
                orderRef = "SAMPLE-ORDER-$orderIndex",
                // Some venues report no client id; keep both shapes in the data.
                clientOid = if (orderIndex % 3 == 0) null else "client-oid-$orderIndex",
                side = if (buy) "BUY" else "SELL",
                orderType = if (limit) "LIMIT" else "MARKET",
                timeInForce = if (limit) "GOOD_TILL_CANCEL" else null,
                status = if (partial) "PARTIALLY_FILLED" else "FILLED",
                limitPrice = if (limit) randomPrice(random) else null,
                quantity = randomPrice(random),
                avgPrice = randomPrice(random),
                createdAt = createdAt,
                updatedAt = createdAt.plus((fillCount + 1).minutes),
                tradeKeys = fillKeys,
            ),
        )
        orderIndex++
    }

    // Orders that never filled: no linked trades, no average price.
    repeat(size.standaloneOrderCount) { index ->
        val createdAt = Instant.fromEpochMilliseconds(startDate.toEpochMilliseconds() + random.nextLong(rangeMillis))
        orders.add(
            ImportOrderIntent(
                key = LocalOrderKey("order-$orderIndex"),
                source = source,
                accountId = exchangeAccountIds.random(random),
                orderRef = "SAMPLE-ORDER-$orderIndex",
                side = if (index % 2 == 0) "BUY" else "SELL",
                orderType = "LIMIT",
                timeInForce = "FILL_OR_KILL",
                status = if (index % 2 == 0) "ACTIVE" else "CANCELED",
                limitPrice = randomPrice(random),
                quantity = randomPrice(random),
                createdAt = createdAt,
            ),
        )
        orderIndex++
    }

    return trades to orders
}

private fun randomPrice(random: Random): String =
    "${random.nextInt(1, PRICE_WHOLE_PART_UPPER_BOUND)}.${random.nextInt(PRICE_CENTS_LOWER_BOUND, PRICE_CENTS_UPPER_BOUND)}"
