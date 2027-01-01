package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Pace
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Placed
import com.moneymanager.domain.model.rules.Placement
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.SignAlgorithm
import com.moneymanager.domain.model.rules.SignAuth
import com.moneymanager.domain.model.rules.SignPart
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.sum
import com.moneymanager.domain.model.rules.text

/** An asset an item names in [field]. */
private fun binanceAsset(field: String): AssetPart = AssetPart(ids = mapOf("Binance asset code" to text("{$field}")))

/** A time Binance gives in milliseconds. */
private fun binanceTime(field: String): Value = Value.Time(read = text("{$field}"), formats = listOf("milliseconds"))

private const val BINANCE_REQUEST_INTERVAL_MILLIS = 350L

// Some paths cost more of Binance's allowance of weight a minute than that interval leaves room for. Each /sapi path has
// its own: 180,000 for the account or 12,000 for the address, as https://developers.binance.com/en/docs/catalog says of
// it. Each interval is a little over the least that stays within it.

/** Fiat orders weigh 45,000 of the account's allowance: four a minute. */
private const val BINANCE_FIAT_ORDER_INTERVAL_MILLIS = 16_000L

/** The withdrawal history weighs 18,000 of the account's allowance: ten a minute. */
private const val BINANCE_WITHDRAWAL_INTERVAL_MILLIS = 6_500L

/** Convert's history weighs 3,000 of the account's allowance: sixty a minute. */
private const val BINANCE_CONVERT_INTERVAL_MILLIS = 1_100L

/** A Simple Earn history weighs 150 of the address's allowance: eighty a minute. */
private const val BINANCE_EARN_INTERVAL_MILLIS = 800L

/** Binance answers 418 to an address that went on asking after a 429, and bans it for a while. */
private val BINANCE_TOO_MANY = listOf(429, 418)

/** What every Binance request whose items are history asks for: the window, page size and offset. */
private const val BINANCE_CRYPTO_ITEMS = "[*]"
private val BINANCE_CRYPTO_WINDOW =
    Window(from = "startTime", to = "endTime", days = 90, goBack = 2190, format = "milliseconds")
private val BINANCE_CRYPTO_PAGING = Paging(kind = PagingKind.OFFSET, send = "offset", size = 1000, sizeParameter = "limit")

private val BINANCE_FIAT_OK = listOf(Condition(value = text("{code}"), isAny = listOf(text("000000"))))
private val BINANCE_FIAT_WINDOW =
    Window(from = "beginTime", to = "endTime", days = 90, goBack = 2190, format = "milliseconds")
private val BINANCE_FIAT_PAGING =
    Paging(kind = PagingKind.OFFSET, send = "page", pages = true, size = 500, sizeParameter = "rows")

private val BINANCE_EARN_WINDOW =
    Window(from = "startTime", to = "endTime", days = 30, goBack = 2190, format = "milliseconds")
private val BINANCE_EARN_PAGING =
    Paging(kind = PagingKind.OFFSET, send = "current", pages = true, size = 100, sizeParameter = "size")

/** The quote coins whose pairs are asked about, for the coins the person has had: Binance lists thousands of pairs. */
private val BINANCE_QUOTES =
    listOf(
        text("USDT"),
        text("FDUSD"),
        text("USDC"),
        text("BUSD"),
        text("TUSD"),
        text("DAI"),
        text("BTC"),
        text("ETH"),
        text("BNB"),
        text("EUR"),
        text("GBP"),
        text("TRY"),
        text("BRL"),
        text("AUD"),
        text("RUB"),
        text("UAH"),
        text("ZAR"),
        text("PLN"),
        text("RON"),
        text("ARS"),
        text("NGN"),
    )

/** A fiat order, in or out, from or to a bank Binance never names. */
private fun binanceFiatOrder(
    type: Int,
    sign: String,
): Request =
    Request(
        name = if (type == 0) "fiatDeposits" else "fiatWithdrawals",
        path = "/sapi/v1/fiat/orders",
        every = BINANCE_FIAT_ORDER_INTERVAL_MILLIS,
        query = mapOf("transactionType" to text("$type")),
        items = "data",
        ok = BINANCE_FIAT_OK,
        window = BINANCE_FIAT_WINDOW,
        paging = BINANCE_FIAT_PAGING,
        rules =
            listOf(
                Rule(
                    conditions =
                        listOf(
                            Condition(value = text("{status}"), isAny = listOf(text("Successful")), not = true),
                        ),
                    then = Then(skip = text("Not paid")),
                ),
                Rule(
                    then =
                        Then(
                            time = binanceTime("createTime"),
                            description = text("Fiat ${if (type == 0) "deposit" else "withdrawal"}"),
                            identifiers = mapOf("Binance fiat order" to text("{orderNo}")),
                            lines =
                                mapOf(
                                    "own" to
                                        LinePart(standing = LineIs.OWN, account = named("Binance"), asset = binanceAsset("fiatCurrency")),
                                    "other" to LinePart(standing = LineIs.CLAIMED),
                                ),
                        ),
                ),
                Rule(
                    name = "Binance's fee",
                    conditions = listOf(Condition(value = text("{totalFee}"), matches = "^[0.]*$", not = true)),
                    then =
                        Then(
                            lines =
                                mapOf(
                                    "own" to
                                        LinePart(
                                            amount = if (type == 0) text("{amount}") else sum(text("-{amount}"), text("-{totalFee}")),
                                        ),
                                    "fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("{totalFee}")),
                                ),
                        ),
                ),
                Rule(then = Then(lines = mapOf("own" to LinePart(amount = text("$sign{amount}"))))),
            ),
    )

/** A purchase of a coin with a card or a bank (0), or its sale (1): a trade, whose fee is in the currency. */
private fun binanceFiatPayment(type: Int): Request =
    Request(
        name = if (type == 0) "fiatPurchases" else "fiatSales",
        path = "/sapi/v1/fiat/payments",
        query = mapOf("transactionType" to text("$type")),
        items = "data",
        ok = BINANCE_FIAT_OK,
        window = BINANCE_FIAT_WINDOW,
        paging = BINANCE_FIAT_PAGING,
        rules =
            listOf(
                Rule(
                    conditions =
                        listOf(
                            Condition(value = text("{status}"), isAny = listOf(text("Completed")), not = true),
                        ),
                    then = Then(skip = text("Not paid")),
                ),
                Rule(
                    then =
                        Then(
                            time = binanceTime("createTime"),
                            description = text("${if (type == 0) "Buy" else "Sell"} {cryptoCurrency} with {fiatCurrency}"),
                            identifiers = mapOf("Binance fiat payment" to text("{orderNo}")),
                            lines =
                                mapOf(
                                    "coin" to
                                        LinePart(
                                            standing = LineIs.OWN,
                                            account = named("Binance"),
                                            asset = binanceAsset("cryptoCurrency"),
                                            amount = text("${if (type == 0) "" else "-"}{obtainAmount}"),
                                            exchanged = true,
                                        ),
                                    "fiat" to
                                        LinePart(
                                            standing = LineIs.OWN,
                                            account = named("Binance"),
                                            asset = binanceAsset("fiatCurrency"),
                                            amount = text("${if (type == 0) "-" else ""}{sourceAmount}"),
                                            exchanged = true,
                                        ),
                                ),
                        ),
                ),
                Rule(
                    name = "Binance's fee",
                    conditions = listOf(Condition(value = text("{totalFee}"), matches = "^[0.]*$", not = true)),
                    then =
                        Then(
                            lines =
                                mapOf(
                                    "fee" to
                                        LinePart(
                                            standing = LineIs.FEE,
                                            feeOf = "fiat",
                                            asset = binanceAsset("fiatCurrency"),
                                            amount = text("{totalFee}"),
                                        ),
                                ),
                        ),
                ),
            ),
    )

/**
 * A Simple Earn reward of one kind. Binance accumulates real-time APR in the Earn wallet; bonus and historical
 * distributed rewards go to Spot. Rewards have no transaction id, so their product, type, time and amount identify them.
 * See Binance's Simple Earn Flexible Products FAQ, "How is APR calculated and distributed for Flexible Products?".
 */
private fun binanceEarnReward(type: String): Request =
    Request(
        name = "earnRewards$type",
        path = "/sapi/v1/simple-earn/flexible/history/rewardsRecord",
        every = BINANCE_EARN_INTERVAL_MILLIS,
        query = mapOf("type" to text(type)),
        items = "rows",
        window = BINANCE_EARN_WINDOW,
        paging = BINANCE_EARN_PAGING,
        rules =
            listOf(
                Rule(
                    conditions =
                        listOf(
                            Condition(value = text("{rewards}"), matches = """^[+-]?0+(?:\.0+)?(?:[eE][+-]?\d+)?$"""),
                        ),
                    then = Then(skip = text("No reward paid")),
                ),
                Rule(
                    then =
                        Then(
                            time = binanceTime("time"),
                            description = text("Simple Earn reward"),
                            set = mapOf("earn product" to firstOf(text("{productId}"), text("{projectId}"))),
                            identifiers = mapOf("Binance earn reward" to text("{asset} {earn product} {type} {time} {rewards}")),
                            lines =
                                mapOf(
                                    "own" to
                                        LinePart(
                                            standing = LineIs.OWN,
                                            account = named(if (type == "REALTIME") "Binance Earn" else "Binance"),
                                            asset = binanceAsset("asset"),
                                            amount = text("{rewards}"),
                                        ),
                                    "other" to LinePart(standing = LineIs.CLAIMED, account = named("Binance Earn Rewards")),
                                ),
                        ),
                ),
            ),
    )

/** Money between the spot wallet and the funding wallet: [type] says which way. */
private fun binanceWalletTransfer(
    type: String,
    sign: String,
): Request =
    Request(
        name = if (type == "MAIN_FUNDING") "toFunding" else "fromFunding",
        path = "/sapi/v1/asset/transfer",
        query = mapOf("type" to text(type)),
        items = "rows",
        window =
            Window(
                from = "startTime",
                to = "endTime",
                days = 30,
                goBack = 135,
                format = "milliseconds",
                skip = listOf(Condition(value = text("{code}"), isAny = listOf(text("-5026")))),
            ),
        paging = Paging(kind = PagingKind.OFFSET, send = "current", pages = true, size = 100, sizeParameter = "size"),
        rules =
            listOf(
                Rule(
                    conditions =
                        listOf(
                            Condition(value = text("{status}"), isAny = listOf(text("CONFIRMED")), not = true),
                        ),
                    then = Then(skip = text("Not done")),
                ),
                Rule(
                    then =
                        Then(
                            time = binanceTime("timestamp"),
                            description = text("${if (type == "MAIN_FUNDING") "To" else "From"} the funding wallet"),
                            identifiers = mapOf("Binance transfer" to text("{tranId}")),
                            lines =
                                mapOf(
                                    "own" to
                                        LinePart(
                                            standing = LineIs.OWN,
                                            account = named("Binance"),
                                            asset = binanceAsset("asset"),
                                            amount = text("$sign{amount}"),
                                        ),
                                    "other" to LinePart(standing = LineIs.CLAIMED, account = named("Binance Funding Wallet")),
                                ),
                        ),
                ),
            ),
    )

/**
 * Binance's REST API, with a key that can only read, each request signed with its secret: the query, with the time it was
 * sent and how late it may arrive, signed with HMAC-SHA256 and sent as `signature`. Everything is in the one account
 * "Binance", as the export's. Deposits and withdrawals go to or come from a blockchain address, named by its network; fiat
 * orders from or to a bank Binance never names. Buying a coin with a card, converting one coin to another and sweeping
 * small balances into BNB are trades. Binance has no list of every trade: `myTrades` asks about one pair at a time, so the
 * pairs asked about are those of `exchangeInfo` whose base the person has had (in any other list) and whose quote is one of
 * the quotes people trade against, walked by trade id. `getUserAsset` is what the spot wallet holds, all of it, when it
 * answered.
 */
internal val BINANCE_API: Strategy
    get() =
        Strategy(
            name = "Binance",
            institution = "Binance",
            api =
                Api(
                    url = "https://api.binance.com",
                    pace = Pace(every = BINANCE_REQUEST_INTERVAL_MILLIS, tooMany = BINANCE_TOO_MANY),
                    connect =
                        Connect(
                            page = "https://www.binance.com/en/my/settings/api-management",
                            steps =
                                listOf(
                                    "Open Binance's API Management page and sign in.",
                                    "Create an API key (system generated) and leave only Enable " +
                                        "Reading ticked.",
                                    "Paste its API key and its secret key below.",
                                ),
                        ),
                    auth =
                        Auth(
                            sign =
                                SignAuth(
                                    algorithm = SignAlgorithm.HMAC_SHA256,
                                    message = listOf(SignPart.Text("{@query}")),
                                    put =
                                        listOf(
                                            Placed(header = "X-MBX-APIKEY", value = "{@key}"),
                                            Placed(query = "timestamp", value = "{@millis}"),
                                            Placed(query = "recvWindow", value = "60000"),
                                        ),
                                    signature = Placement(query = "signature"),
                                ),
                        ),
                ),
            requests =
                listOf(
                    Request(
                        name = "deposits",
                        path = "/sapi/v1/capital/deposit/hisrec",
                        items = BINANCE_CRYPTO_ITEMS,
                        window = BINANCE_CRYPTO_WINDOW,
                        paging = BINANCE_CRYPTO_PAGING,
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{status}"), isAny = listOf(text("1")), not = true)),
                                    then = Then(skip = text("Not credited")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = binanceTime("insertTime"),
                                            description = text("Deposit of {coin}"),
                                            identifiers =
                                                mapOf(
                                                    "Binance deposit" to text("{id}"),
                                                    "Blockchain transaction" to text("{txId}"),
                                                ),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("coin"),
                                                            amount = text("{amount}"),
                                                        ),
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name = firstOf(text("{network}:{address}"), text("{address}")),
                                                                    ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "withdrawals",
                        path = "/sapi/v1/capital/withdraw/history",
                        every = BINANCE_WITHDRAWAL_INTERVAL_MILLIS,
                        items = BINANCE_CRYPTO_ITEMS,
                        window = BINANCE_CRYPTO_WINDOW,
                        paging = BINANCE_CRYPTO_PAGING,
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{status}"), isAny = listOf(text("6")), not = true)),
                                    then = Then(skip = text("Not completed")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time =
                                                Value.Time(
                                                    read = text("{applyTime}"),
                                                    formats = listOf("yyyy-MM-dd HH:mm:ss"),
                                                    zone = text("UTC"),
                                                ),
                                            description = text("Withdrawal of {coin}"),
                                            identifiers =
                                                mapOf(
                                                    "Binance withdrawal" to text("{id}"),
                                                    "Blockchain transaction" to text("{txId}"),
                                                ),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("coin"),
                                                            amount = sum(text("-{amount}"), text("-{transactionFee}")),
                                                        ),
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name = firstOf(text("{network}:{address}"), text("{address}")),
                                                                    ),
                                                                ),
                                                            amount = text("{amount}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Binance's fee",
                                    conditions = listOf(Condition(value = text("{transactionFee}"), matches = "^[0.]*$", not = true)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "fee" to
                                                        LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("{transactionFee}")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    binanceFiatOrder(0, ""),
                    binanceFiatOrder(1, "-"),
                    binanceFiatPayment(0),
                    binanceFiatPayment(1),
                    Request(
                        name = "conversions",
                        path = "/sapi/v1/convert/tradeFlow",
                        every = BINANCE_CONVERT_INTERVAL_MILLIS,
                        items = "list",
                        window = Window(from = "startTime", to = "endTime", days = 30, goBack = 2190, format = "milliseconds"),
                        rules =
                            listOf(
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{orderStatus}"), isAny = listOf(text("SUCCESS")), not = true),
                                        ),
                                    then = Then(skip = text("Not converted")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = binanceTime("createTime"),
                                            description = text("Convert {fromAsset} to {toAsset}"),
                                            identifiers = mapOf("Binance convert order" to text("{orderId}")),
                                            lines =
                                                mapOf(
                                                    "from" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("fromAsset"),
                                                            amount = text("-{fromAmount}"),
                                                            exchanged = true,
                                                        ),
                                                    "to" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("toAsset"),
                                                            amount = text("{toAmount}"),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "earnSubscriptions",
                        path = "/sapi/v1/simple-earn/flexible/history/subscriptionRecord",
                        every = BINANCE_EARN_INTERVAL_MILLIS,
                        items = "rows",
                        window = BINANCE_EARN_WINDOW,
                        paging = BINANCE_EARN_PAGING,
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{status}"), isAny = listOf(text("SUCCESS")), not = true)),
                                    then = Then(skip = text("Not subscribed")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = binanceTime("time"),
                                            description = text("Simple Earn subscription"),
                                            identifiers = mapOf("Binance earn subscription" to text("{purchaseId}")),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("asset"),
                                                            amount = text("-{amount}"),
                                                        ),
                                                    "other" to LinePart(standing = LineIs.CLAIMED, account = named("Binance Earn")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "earnRedemptions",
                        path = "/sapi/v1/simple-earn/flexible/history/redemptionRecord",
                        every = BINANCE_EARN_INTERVAL_MILLIS,
                        items = "rows",
                        window = BINANCE_EARN_WINDOW,
                        paging = BINANCE_EARN_PAGING,
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{status}"), isAny = listOf(text("PAID")), not = true)),
                                    then = Then(skip = text("Not paid")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = binanceTime("time"),
                                            description = text("Simple Earn redemption"),
                                            identifiers = mapOf("Binance earn redemption" to text("{redeemId}")),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("asset"),
                                                            amount = text("{amount}"),
                                                        ),
                                                    "other" to LinePart(standing = LineIs.CLAIMED, account = named("Binance Earn")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    binanceEarnReward("BONUS"),
                    binanceEarnReward("REALTIME"),
                    binanceEarnReward("REWARDS"),
                    Request(
                        name = "smallBalances",
                        path = "/sapi/v1/asset/dribblet",
                        items = "userAssetDribblets[*].userAssetDribbletDetails",
                        window = Window(from = "startTime", to = "endTime", days = 30, goBack = 2190, format = "milliseconds"),
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            time = binanceTime("operateTime"),
                                            description = text("Small balances to BNB"),
                                            identifiers = mapOf("Binance small balances" to text("{transId}")),
                                            record = RecordKey(key = text("small balances"), within = 2),
                                            lines =
                                                mapOf(
                                                    "from" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("fromAsset"),
                                                            amount = text("-{amount}"),
                                                            exchanged = true,
                                                        ),
                                                    "bnb" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = AssetPart(ids = mapOf("Binance asset code" to text("BNB"))),
                                                            amount = sum(text("{transferedAmount}"), text("-{serviceChargeAmount}")),
                                                            exchanged = true,
                                                        ),
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "bnb",
                                                            asset = AssetPart(ids = mapOf("Binance asset code" to text("BNB"))),
                                                            amount = text("{serviceChargeAmount}"),
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "distributions",
                        path = "/sapi/v1/asset/assetDividend",
                        query = mapOf("limit" to text("500")),
                        items = "rows",
                        window = Window(from = "startTime", to = "endTime", days = 180, goBack = 2190, format = "milliseconds"),
                        rules =
                            listOf(
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{enInfo}"), isAny = listOf(text("Flexible"))),
                                            Condition(
                                                value =
                                                    text(
                                                        "{@earnRewardsBONUS[asset=asset,rewards~0=amount,time~7200000=div" +
                                                            "Time].asset}",
                                                    ),
                                                blank = false,
                                            ),
                                        ),
                                    then = Then(skip = text("The same flexible reward is in the Earn history")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = binanceTime("divTime"),
                                            description = firstOf(text("{enInfo}"), text("Distribution")),
                                            identifiers = mapOf("Binance distribution" to text("{tranId}")),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("asset"),
                                                            amount = text("{amount}"),
                                                        ),
                                                    "other" to LinePart(standing = LineIs.CLAIMED, account = named("Binance Distribution")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    binanceWalletTransfer("MAIN_FUNDING", "-"),
                    binanceWalletTransfer("FUNDING_MAIN", ""),
                    Request(
                        name = "holdings",
                        path = "/sapi/v3/asset/getUserAsset",
                        method = "POST",
                        items = "[*]",
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{@responded}"), formats = listOf("iso")),
                                            description = text("What the spot wallet holds"),
                                            record = RecordKey(text("balances")),
                                            allBalances = true,
                                            lines =
                                                mapOf(
                                                    "balance" to
                                                        LinePart(
                                                            standing = LineIs.BALANCE,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("asset"),
                                                            amount =
                                                                sum(
                                                                    text("{free}"),
                                                                    text("{locked}"),
                                                                    text("{freeze}"),
                                                                    text("{withdrawing}"),
                                                                    text("{ipoable}"),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "pairs",
                        path = "/api/v3/exchangeInfo",
                        items = "symbols",
                        keep = false,
                        signed = false,
                    ),
                    Request(
                        name = "trades",
                        forEach = "pairs",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{@pairs.baseAsset}"),
                                    isAny =
                                        listOf(
                                            text("{@holdings[*].asset}"),
                                            text("{@deposits[*].coin}"),
                                            text("{@withdrawals[*].coin}"),
                                            text("{@conversions[*].fromAsset}"),
                                            text("{@conversions[*].toAsset}"),
                                            text("{@fiatPurchases[*].cryptoCurrency}"),
                                            text("{@fiatSales[*].cryptoCurrency}"),
                                            text("{@earnSubscriptions[*].asset}"),
                                            text("{@earnRedemptions[*].asset}"),
                                            text("{@earnRewardsBONUS[*].asset}"),
                                            text("{@earnRewardsREALTIME[*].asset}"),
                                            text("{@earnRewardsREWARDS[*].asset}"),
                                            text("{@distributions[*].asset}"),
                                            text("{@smallBalances[*].fromAsset}"),
                                            text("{@toFunding[*].asset}"),
                                            text("{@fromFunding[*].asset}"),
                                        ),
                                ),
                                Condition(value = text("{@pairs.quoteAsset}"), isAny = BINANCE_QUOTES),
                            ),
                        path = "/api/v3/myTrades",
                        items = "[*]",
                        query = mapOf("symbol" to text("{@pairs.symbol}"), "fromId" to text("0")),
                        paging =
                            Paging(
                                kind = PagingKind.LAST,
                                send = "fromId",
                                read = "id",
                                add = 1L,
                                size = 1000,
                                sizeParameter = "limit",
                            ),
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            time = binanceTime("time"),
                                            description = text("{@pairs.baseAsset}/{@pairs.quoteAsset}"),
                                            identifiers = mapOf("Binance trade" to text("{symbol} {id}")),
                                            fillOf = mapOf("Binance order number" to text("{symbol} {orderId}")),
                                            lines =
                                                mapOf(
                                                    "base" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("@pairs.baseAsset"),
                                                            exchanged = true,
                                                        ),
                                                    "quote" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("@pairs.quoteAsset"),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "A purchase paying its commission in what it buys",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{isBuyer}"), isAny = listOf(text("true"))),
                                            Condition(value = text("{commissionAsset}"), isAny = listOf(text("{@pairs.baseAsset}"))),
                                        ),
                                    then =
                                        Then(
                                            lines = mapOf("base" to LinePart(amount = sum(text("{qty}"), text("-{commission}")))),
                                        ),
                                ),
                                Rule(
                                    name = "A sale paying its commission in what it sells",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{isBuyer}"), isAny = listOf(text("false"))),
                                            Condition(value = text("{commissionAsset}"), isAny = listOf(text("{@pairs.baseAsset}"))),
                                        ),
                                    then =
                                        Then(
                                            lines = mapOf("base" to LinePart(amount = sum(text("-{qty}"), text("-{commission}")))),
                                        ),
                                ),
                                Rule(
                                    name = "A purchase paying its commission in what it pays with",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{isBuyer}"), isAny = listOf(text("true"))),
                                            Condition(
                                                value = text("{commissionAsset}"),
                                                isAny = listOf(text("{@pairs.quoteAsset}")),
                                            ),
                                        ),
                                    then =
                                        Then(
                                            lines = mapOf("quote" to LinePart(amount = sum(text("-{quoteQty}"), text("-{commission}")))),
                                        ),
                                ),
                                Rule(
                                    name = "A sale paying its commission in what it receives",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{isBuyer}"), isAny = listOf(text("false"))),
                                            Condition(
                                                value = text("{commissionAsset}"),
                                                isAny = listOf(text("{@pairs.quoteAsset}")),
                                            ),
                                        ),
                                    then =
                                        Then(
                                            lines = mapOf("quote" to LinePart(amount = sum(text("{quoteQty}"), text("-{commission}")))),
                                        ),
                                ),
                                Rule(
                                    name = "A purchase",
                                    conditions = listOf(Condition(value = text("{isBuyer}"), isAny = listOf(text("true")))),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "base" to LinePart(amount = text("{qty}")),
                                                    "quote" to LinePart(amount = text("-{quoteQty}")),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "A sale",
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "base" to LinePart(amount = text("-{qty}")),
                                                    "quote" to LinePart(amount = text("{quoteQty}")),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Commission paid in what it buys or sells",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{commissionAsset}"), isAny = listOf(text("{@pairs.baseAsset}"))),
                                            Condition(value = text("{commission}"), matches = "^[0.]*$", not = true),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "base",
                                                            asset = binanceAsset("commissionAsset"),
                                                            amount = text("{commission}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Commission paid in the quote",
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{commissionAsset}"),
                                                isAny = listOf(text("{@pairs.quoteAsset}")),
                                            ),
                                            Condition(value = text("{commission}"), matches = "^[0.]*$", not = true),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "quote",
                                                            asset = binanceAsset("commissionAsset"),
                                                            amount = text("{commission}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Commission paid in a third coin, such as BNB",
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{commissionAsset}"),
                                                isAny = listOf(text("{@pairs.baseAsset}"), text("{@pairs.quoteAsset}")),
                                                not = true,
                                            ),
                                            Condition(value = text("{commission}"), matches = "^[0.]*$", not = true),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "paid" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Binance"),
                                                            asset = binanceAsset("commissionAsset"),
                                                            amount = text("-{commission}"),
                                                            exchanged = true,
                                                        ),
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "paid",
                                                            asset = binanceAsset("commissionAsset"),
                                                            amount = text("{commission}"),
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                ),
        )
