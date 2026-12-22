package com.moneymanager.core.sampledata

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.Gap
import com.moneymanager.core.model.GapKind
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.ImportLine
import com.moneymanager.core.model.ImportRecord
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.OrderMeasure
import com.moneymanager.core.model.OrderNumber
import com.moneymanager.core.model.OrderQuantity
import com.moneymanager.core.model.OrderRecord
import com.moneymanager.core.model.OrderSide
import com.moneymanager.core.model.OrderState
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.time.Duration.Companion.hours

internal const val EXCHANGE_FILE = "exchange-trades.csv"
internal const val WALLET_FILE = "crypto-wallet.csv"
internal const val COMPARISON_FILE = "koinly-export.csv"
internal const val COMPARISON = "Koinly"

internal const val OPEN_GAP = "Withdrawal fee"
internal const val ANSWERED_GAP = "Network fee"
internal const val CLOSED_GAP = "Exchange fee"

private const val EXCHANGE = "Coinvault Exchange"
private const val WALLET = "Hardware Wallet"

private fun money(code: String) = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(code))))

private fun coin(ticker: String) = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.Ticker(ticker))))

private val BTC = coin("BTC")
private val ETH = coin("ETH")
private val GBP = money("GBP")

private class Amount(
    val account: String,
    val amount: String,
    val asset: AssetRecord,
    val standing: Standing = Standing.Own,
    val exchanged: Boolean = false,
)

private class Event(
    val daysAgo: Int,
    val description: String,
    val lines: List<Amount>,
    val gaps: List<Gap> = emptyList(),
    val order: OrderNumber? = null,
    val fee: Int? = null,
)

/** A file made of records, for what no built-in strategy gives: orders, gaps, coins and a comparison. */
private fun SampleContext.file(
    name: String,
    events: List<Event>,
    institution: String? = null,
    comparison: String? = null,
    orders: List<OrderRecord> = emptyList(),
): FileBatch {
    val records =
        events.mapIndexed { index, event ->
            val row = SourceRow(0, index + 1)
            val lines =
                event.lines.mapIndexed { column, line ->
                    ImportLine(
                        line.standing,
                        if (column == event.fee) {
                            LineAccount.FeeOf(0)
                        } else {
                            LineAccount.Reported(AccountRecord(listOf(Fact(line.account)), emptyList()))
                        },
                        line.asset,
                        BigDecimal(line.amount),
                        setOf(row),
                        listOf(Place.Cell(0, row.row, column)),
                        exchanged = line.exchanged,
                    )
                }
            ImportRecord(
                EventTime.Exact(dates.daysAgo(event.daysAgo).atStartOfDayIn(TimeZone.UTC) + 10.hours),
                event.description,
                lines = lines,
                gaps = event.gaps,
                fillOf = event.order,
            )
        }
    val rows = events.indices.associate { index -> SourceRow(0, index + 1) to events[index].lines.map { it.amount } }
    val batch =
        ImportBatch(
            SourceKey("sample:$name"),
            comparison = comparison,
            producedAt = now,
            reading = Reading(name, institution = institution),
            records = records,
            orders = orders,
        )
    return FileBatch(name, rows, batch, name.encodeToByteArray())
}

private fun trade(
    daysAgo: Int,
    description: String,
    pounds: String,
    coins: String,
    asset: AssetRecord,
    order: OrderNumber,
) = Event(
    daysAgo,
    description,
    listOf(Amount(EXCHANGE, pounds, GBP, exchanged = true), Amount(EXCHANGE, coins, asset, exchanged = true)),
    order = order,
)

internal suspend fun SampleContext.addBatches() {
    val filled = OrderNumber("Coinvault order", "1001")
    val open = OrderNumber("Coinvault order", "1002")
    val exchange = AccountRecord(listOf(Fact(EXCHANGE)), emptyList())
    val orders =
        listOf(filled to OrderState.FILLED, open to OrderState.OPEN).map { [number, state] ->
            OrderRecord(
                number,
                exchange,
                dates.daysAgo(80).atStartOfDayIn(TimeZone.UTC),
                OrderSide.BUY,
                BTC,
                GBP,
                state,
                OrderQuantity(OrderMeasure.ASSET, BigDecimal("0.05")),
                BigDecimal("40000"),
                mapOf("Good until" to "cancelled"),
            )
        }
    val deposit =
        Event(
            85,
            "Deposit",
            listOf(Amount(EXCHANGE, "3000", GBP), Amount("Santander", "-3000", GBP, Standing.Claimed)),
        )
    val trades =
        listOf(
            deposit,
            trade(79, "Bought BTC", "-1200", "0.03", BTC, filled),
            trade(78, "Bought more BTC", "-800", "0.02", BTC, filled),
            Event(
                75,
                "Bought ETH with a fee",
                listOf(
                    Amount(EXCHANGE, "-500", GBP, exchanged = true),
                    Amount(EXCHANGE, "0.25", ETH, exchanged = true),
                    Amount(EXCHANGE, "1.50", GBP, Standing.Claimed),
                ),
                fee = 2,
            ),
            Event(
                70,
                "Withdrawal of BTC",
                listOf(Amount(EXCHANGE, "-0.01", BTC)),
                gaps = listOf(Gap(OPEN_GAP, GapKind.PART)),
            ),
            Event(
                65,
                "Withdrawal of ETH",
                listOf(Amount(EXCHANGE, "-0.1", ETH)),
                gaps = listOf(Gap(ANSWERED_GAP, GapKind.PART)),
            ),
            Event(
                60,
                "Withdrawal of BTC again",
                listOf(Amount(EXCHANGE, "-0.002", BTC)),
                gaps = listOf(Gap(CLOSED_GAP, GapKind.PART)),
            ),
        )
    val wallet =
        listOf(Event(70, "Received BTC", listOf(Amount(WALLET, "0.0095", BTC), Amount(EXCHANGE, "-0.0095", BTC, Standing.Claimed))))
    val comparison =
        listOf(
            Event(85, "Deposit", listOf(Amount(EXCHANGE, "3000", GBP), Amount("Santander", "-3000", GBP, Standing.Claimed))),
            Event(62, "Airdrop", listOf(Amount(EXCHANGE, "12", coin("DOGE")), Amount("Airdrops", "-12", coin("DOGE"), Standing.Claimed))),
            Event(
                61,
                "Referral reward",
                listOf(Amount(EXCHANGE, "5", coin("DOGE")), Amount("Airdrops", "-5", coin("DOGE"), Standing.Claimed)),
            ),
        )
    apply(
        ImportRequest(
            listOf(
                file(EXCHANGE_FILE, trades, institution = "Coinvault", orders = orders),
                file(WALLET_FILE, wallet),
                file(COMPARISON_FILE, comparison, comparison = COMPARISON),
            ),
            now,
        ),
    )
}
