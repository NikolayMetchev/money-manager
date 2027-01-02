package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.GapKindPart
import com.moneymanager.domain.model.rules.GapPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

// The exchange's own exports, from its Orders page. Each begins with a disclaimer and the export's date, above the heading.

private const val STAKING_ACCOUNT = "Crypto.com Exchange Staking"

private val EXPORT_TIME =
    Value.Time(read = text("{Time (UTC)}"), formats = listOf("yyyy-MM-dd HH:mm:ss.SSS", "yyyy-MM-dd HH:mm:ss"), zone = text("UTC"))

/**
 * The exchange's trade history export: a row for each trade, with the same id as the API gives it, so a trade from both is one.
 * The export rounds a fee to eight decimals, and the value of the trade to fewer than it was, which is why that is worked out
 * from the price.
 */
internal val CRYPTO_COM_EXCHANGE_TRADES_CSV: Strategy
    get() =
        Strategy(
            name = "Crypto.com Exchange Trade History CSV",
            institution = "Crypto.com",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Order ID",
                            "Trade ID",
                            "Time (UTC)",
                            "Symbol",
                            "Side",
                            "Trade Price",
                            "Trade Amount",
                            "Volume of Business",
                            "Fee",
                            "Fee Currency",
                        ),
                ),
            rules =
                cryptoComTradeRules(
                    CryptoComTrade(
                        id = "{Trade ID}",
                        order = "{Order ID}",
                        time = EXPORT_TIME,
                        side = "{Side}",
                        pair = "{Symbol}",
                        quantity = "{Trade Amount}",
                        price = "{Trade Price}",
                        fee = "{Fee}",
                        feeAsset = "{Fee Currency}",
                    ),
                ),
        )

/** The exchange's order history export. It leaves out the price an order was limited to, which only the API gives. */
internal val CRYPTO_COM_EXCHANGE_ORDERS_CSV: Strategy
    get() =
        Strategy(
            name = "Crypto.com Exchange Order History CSV",
            institution = "Crypto.com",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Order ID",
                            "Time (UTC)",
                            "Pair",
                            "Order Type",
                            "Side",
                            "Order Amount",
                            "Average Price",
                            "Deal Volume",
                            "Total",
                            "Trigger Condition",
                            "Status",
                        ),
                ),
            rules =
                listOf(
                    cryptoComOrderRule(
                        CryptoComOrder(
                            number = "{Order ID}",
                            placed = EXPORT_TIME,
                            side = "{Side}",
                            pair = "{Pair}",
                            status = "{Status}",
                            quantity = "{Order Amount}",
                            limit = null,
                            attributes = mapOf("Order type" to "{Order Type}", "Average price" to "{Average Price}"),
                        ),
                    ),
                ),
        )

/** What is staked is named `SUI.staked`: it is the same coin, in an account of its own. */
private val STAKED = Condition(value = text("{Instrument}"), matches = """\.staked$""")

private fun journalIs(vararg types: String) = Condition(value = text("{Journal Type}"), isAny = types.map(::text))

/**
 * The exchange's transactions export: a signed row for everything that moved a coin, with an id. A trade has a row for each coin
 * and one for its fee, which share its trade id, the one the API and the trade history give it. Small balances swept into CRO
 * are rows of one moment. Coins that are staked move to `Crypto.com Exchange Staking` and back, where their rewards arrive.
 * `OFFCHAIN` is between the exchange and the app. A withdrawal's amount includes its fee, without saying how much that was.
 */
internal val CRYPTO_COM_EXCHANGE_TRANSACTIONS_CSV: Strategy
    get() =
        Strategy(
            name = "Crypto.com Exchange Transactions CSV",
            institution = "Crypto.com",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Journal ID",
                            "Time (UTC)",
                            "Event Date",
                            "Journal Type",
                            "Instrument",
                            "Taker Side",
                            "Side",
                            "Transaction Quantity",
                            "Transaction Cost",
                            "Realized PNL",
                            "Order ID",
                            "Trade ID",
                            "Trade Match ID",
                            "Client Order Id",
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        conditions = listOf(Condition(value = text("{Transaction Quantity}"), matches = "^-?[0.]*$")),
                        then = Then(skip = text("Moves nothing")),
                    ),
                    Rule(
                        name = "The same move again, as the staked coins say it",
                        conditions = listOf(journalIs("STAKING", "UNSTAKING"), STAKED),
                        then = Then(skip = text("The row of the coin itself says it")),
                    ),
                    Rule(
                        name = "Coins that are staked",
                        conditions = listOf(STAKED),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                account = named(STAKING_ACCOUNT),
                                                asset =
                                                    AssetPart(
                                                        ids =
                                                            mapOf(
                                                                "Crypto.com asset code" to
                                                                    Value.Cases(
                                                                        read = text("{Instrument}"),
                                                                        cases = listOf(Case("""^(.+)\.staked$""", text("$1"))),
                                                                    ),
                                                            ),
                                                    ),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        then =
                            Then(
                                time = EXPORT_TIME,
                                description =
                                    Value.Cases(
                                        read = text("{Journal Type}"),
                                        cases =
                                            listOf(
                                                Case("^TRAD(?:ING|E_FEE)$", text("Trade")),
                                                Case("^CRYPTO_DUSTING$", text("Small balances converted")),
                                                Case("^STAKING$", text("Staked")),
                                                Case("^UNSTAKING$", text("Unstaked")),
                                                Case("^STAKING_REWARDS$", text("Staking reward")),
                                                Case("^SOFT_STAKE_REWARD$", text("Soft staking reward")),
                                                Case("^O(?:FF|N)CHAIN_DEPOSIT$", text("Deposit of {Instrument}")),
                                                Case("^O(?:FF|N)CHAIN_WITHDRAWAL$", text("Withdrawal of {Instrument}")),
                                                Case("^(.+)$", text("$1")),
                                            ),
                                    ),
                                identifiers = mapOf("Crypto.com journal id" to text("{Journal ID}")),
                                attributes = mapOf("Crypto.com journal type" to text("{Journal Type}")),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named(CRYPTO_COM_EXCHANGE_ACCOUNT),
                                                asset = cryptoComAsset("{Instrument}"),
                                                amount = text("{Transaction Quantity}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "One side of a trade, or its fee",
                        conditions = listOf(journalIs("TRADING", "TRADE_FEE")),
                        then =
                            Then(
                                record = RecordKey(text("trade {Trade ID}")),
                                identifiers = mapOf(CRYPTO_COM_TRADE_ID to text("{Trade ID}")),
                                fillOf = mapOf(CRYPTO_COM_ORDER_NUMBER to text("{Order ID}")),
                                lines = mapOf("own" to LinePart(exchanged = true)),
                            ),
                    ),
                    Rule(
                        name = "A sweep of small balances into CRO",
                        conditions = listOf(journalIs("CRYPTO_DUSTING")),
                        then =
                            Then(
                                record = RecordKey(key = text("small balances"), within = 1),
                                lines = mapOf("own" to LinePart(exchanged = true)),
                            ),
                    ),
                    Rule(
                        name = "The fee of a sweep, taken from the CRO it gave",
                        conditions =
                            listOf(
                                journalIs("CRYPTO_DUSTING"),
                                Condition(value = text("{Instrument} {Transaction Quantity}"), matches = "^CRO -"),
                            ),
                        then = Then(lines = mapOf("fee" to CHARGED)),
                    ),
                    Rule(
                        name = "A fee",
                        conditions = listOf(journalIs("TRADE_FEE", "FEES")),
                        then = Then(lines = mapOf("fee" to CHARGED)),
                    ),
                    Rule(
                        name = "Coins staked, or taken back",
                        conditions = listOf(journalIs("STAKING", "UNSTAKING")),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named(STAKING_ACCOUNT)))),
                    ),
                    Rule(
                        name = "A reward for staking",
                        conditions = listOf(journalIs("STAKING_REWARDS", "SOFT_STAKE_REWARD")),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("$STAKING_ACCOUNT Rewards"))),
                            ),
                    ),
                    Rule(
                        name = "Between the exchange and the app",
                        conditions = listOf(journalIs("OFFCHAIN_DEPOSIT", "OFFCHAIN_WITHDRAWAL")),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Crypto.com")))),
                    ),
                    Rule(
                        name = "A withdrawal, whose fee is included",
                        conditions = listOf(journalIs("ONCHAIN_WITHDRAWAL")),
                        then = Then(gaps = listOf(GapPart(name = "Withdrawal fee", kind = GapKindPart.PART))),
                    ),
                    Rule(
                        name = "Anything else, which doesn't say where from or where to",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Journal Type}"),
                                    matches = "^(?:TRADING|TRADE_FEE|CRYPTO_DUSTING|FEES|(?:UN)?STAKING)$",
                                    not = true,
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED))),
                    ),
                ),
        )

/** What the row's own line lost, which went to the account's fee account. */
private val CHARGED: LinePart
    get() = LinePart(standing = LineIs.FEE, feeOf = "own", amount = cryptoComUnsigned("{Transaction Quantity}"))
