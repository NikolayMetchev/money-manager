@file:Suppress("MagicNumber") // The provider's window lengths and page limits are part of its API.

package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.GapKindPart
import com.moneymanager.domain.model.rules.GapPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Pace
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Placed
import com.moneymanager.domain.model.rules.Placement
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.ServerTime
import com.moneymanager.domain.model.rules.Sign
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

private fun bybitAsset(field: String): AssetPart = AssetPart(ids = mapOf("Bybit asset code" to text("{$field}")))

private fun bybitCsv(
    name: String,
    columns: List<String>,
    time: String,
    amount: String,
    coin: String,
    internal: String,
    rules: List<Rule>,
    target: String,
): Strategy =
    Strategy(
        name = "Bybit $name CSV",
        institution = "Bybit",
        recognise =
            Recognise(
                kind = FileKind.CSV,
                columns = columns,
                conditions = listOf(Condition(value = text("{Uid}"), matches = """^\s*\d+\s*$""")),
            ),
        rules =
            listOf(
                Rule(
                    conditions = listOf(Condition(value = text("{Type}"), matches = internal)),
                    then = Then(skip = text("Movement between Bybit wallets")),
                ),
                Rule(
                    conditions = listOf(Condition(value = text("{$amount}"), matches = """^[+-]?0+(?:\.0+)?$""")),
                    then = Then(skip = text("Moves nothing")),
                ),
                Rule(
                    then =
                        Then(
                            time =
                                Value.Time(
                                    read = text("{$time}"),
                                    formats = listOf("yyyy-MM-dd HH:mm:ss"),
                                    zone = text("UTC"),
                                ),
                            description = firstOf(text("{Type}"), text("Convert")),
                            attributes = mapOf("Bybit UID" to text("{Uid}"), "Bybit type" to text("{Type}")),
                            lines =
                                mapOf(
                                    "own" to
                                        LinePart(
                                            standing = LineIs.OWN,
                                            account = named("Bybit"),
                                            asset = bybitAsset(coin),
                                            amount = text("{$amount}"),
                                        ),
                                ),
                        ),
                ),
            ) +
                rules +
                listOf(
                    Rule(
                        conditions = listOf(Condition(value = text("{Type}"), matches = target)),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED))),
                    ),
                ),
    )

internal val BYBIT_SPOT_CSV =
    bybitCsv(
        "Spot",
        listOf("Uid", "Type", "Coin", "Amount", "Wallet Balance", "Time(UTC)"),
        "Time(UTC)",
        "Amount",
        "Coin",
        "^internalAccountTransfer",
        listOf(
            Rule(
                conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("tradingFee")))),
                then =
                    Then(
                        lines = mapOf("fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("-{Amount}"))),
                    ),
            ),
            Rule(
                conditions = listOf(Condition(value = text("{Type}"), blank = true)),
                then =
                    Then(
                        record = RecordKey(key = text("trade"), within = 1),
                        lines = mapOf("own" to LinePart(exchanged = true)),
                    ),
            ),
            Rule(
                conditions = listOf(Condition(value = text("{Type}"), matches = "^(?:trade|tradingFee)$")),
                then =
                    Then(
                        record = RecordKey(key = text("trade"), within = 1),
                        lines = mapOf("own" to LinePart(exchanged = true)),
                    ),
            ),
        ),
        "^user(?:Deposit|Withdraw).*",
    )

internal val BYBIT_FUNDING_CSV =
    bybitCsv(
        "Funding",
        listOf("Uid", "Date & Time(UTC)", "Coin", "QTY", "Type", "Account Balance", "Description"),
        "Date & Time(UTC)",
        "QTY",
        "Coin",
        "^Transfer (?:in|out)$",
        listOf(
            Rule(then = Then(attributes = mapOf("Bybit description" to text("{Description}")))),
            Rule(
                conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("Withdraw")))),
                then = Then(gaps = listOf(GapPart(name = "Withdrawal fee", kind = GapKindPart.PART))),
            ),
        ),
        "^(?:Deposit|Withdraw)$",
    )

internal val BYBIT_UNIFIED_CSV =
    bybitCsv(
        "Unified",
        listOf(
            "Uid",
            "Currency",
            "Contract",
            "Type",
            "Direction",
            "Quantity",
            "Position",
            "Filled Price",
            "Funding",
            "Fee Paid",
            "Cash Flow",
            "Change",
            "Wallet Balance",
            "Action",
            "Time(UTC)",
        ),
        "Time(UTC)",
        "Change",
        "Currency",
        "^TRANSFER_(?:IN|OUT)$",
        listOf(
            Rule(
                then =
                    Then(
                        attributes = mapOf("Bybit contract" to text("{Contract}")),
                        lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Bybit Derivatives"))),
                    ),
            ),
        ),
        "a^",
    )

private fun bybitWindow(
    days: Int,
    goBack: Int,
) = Window(
    from = "startTime",
    to = "endTime",
    days = days,
    goBack = goBack,
    format = "milliseconds",
    skip =
        listOf(
            Condition(
                value = text("{retMsg}"),
                matches = "(?i)cannot exceed|out of range|range is too large|time range too large",
            ),
        ),
)

private fun bybitPaging(size: Int) =
    Paging(
        kind = PagingKind.TOKEN,
        send = "cursor",
        read = "{result.nextPageCursor}",
        decode = true,
        size = size,
        sizeParameter = "limit",
    )

private fun bybitTime(
    field: String,
    format: String = "milliseconds",
): Value = Value.Time(read = text("{$field}"), formats = listOf(format))

private fun bybitTransfer(
    name: String,
    path: String,
    status: String,
    field: String,
    time: String,
    format: String,
    withdrawal: Boolean,
): Request =
    Request(
        name = name,
        path = path,
        items = "result.rows",
        window = bybitWindow(30, 2190),
        paging = bybitPaging(50),
        ok = listOf(Condition(value = text("{retCode}"), isAny = listOf(text("0")))),
        rules =
            listOf(
                Rule(
                    conditions = listOf(Condition(value = text("{status}"), isAny = listOf(text(status)), not = true)),
                    then = Then(skip = text("Not completed")),
                ),
                Rule(
                    then =
                        Then(
                            time = bybitTime(time, format),
                            description = text("$name {coin}"),
                            identifiers =
                                mapOf(
                                    "Bybit withdrawal" to text("{withdrawId}"),
                                    "Blockchain transaction" to text("{txID}"),
                                ),
                            lines =
                                mapOf(
                                    "own" to
                                        LinePart(
                                            standing = LineIs.OWN,
                                            account = named("Bybit"),
                                            asset = bybitAsset("coin"),
                                            amount = if (withdrawal) sum(text("-{amount}"), text("-{withdrawFee}")) else text("{amount}"),
                                        ),
                                    "other" to
                                        LinePart(
                                            standing = LineIs.CLAIMED,
                                            account = described(AccountPart(name = firstOf(text("{chain}:{$field}"), text("{$field}")))),
                                            amount = text("${if (withdrawal) "" else "-"}{amount}"),
                                        ),
                                ),
                        ),
                ),
                if (withdrawal) {
                    Rule(
                        then = Then(lines = mapOf("fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("{withdrawFee}")))),
                    )
                } else {
                    Rule(
                        conditions = listOf(Condition(value = text("{successAt}"), isAny = listOf(text("0")))),
                        then =
                            Then(
                                time = Value.Time(read = text("{@windowFrom}"), formats = listOf("milliseconds")),
                                attributes =
                                    mapOf(
                                        "Event time range start" to text("{@windowFrom}"),
                                        "Event time range end" to text("{@windowTo}"),
                                    ),
                            ),
                    )
                },
            ),
    )

private fun bybitDerivatives(category: String): Request =
    Request(
        name = "derivatives $category",
        path = "/v5/account/transaction-log",
        query = mapOf("accountType" to text("UNIFIED"), "category" to text(category)),
        items = "result.list",
        window = bybitWindow(7, 720),
        paging = bybitPaging(50),
        ok = listOf(Condition(value = text("{retCode}"), isAny = listOf(text("0")))),
        rules =
            listOf(
                Rule(
                    conditions =
                        listOf(
                            Condition(
                                value = text("{type}"),
                                isAny =
                                    listOf(
                                        text("TRADE"),
                                        text("SETTLEMENT"),
                                        text("DELIVERY"),
                                        text("LIQUIDATION"),
                                        text("ADL"),
                                    ),
                                not = true,
                            ),
                        ),
                    then = Then(skip = text("Not a derivatives movement")),
                ),
                Rule(
                    conditions = listOf(Condition(value = text("{change}"), matches = """^[+-]?0+(?:\.0+)?$""")),
                    then = Then(skip = text("Moves nothing")),
                ),
                Rule(
                    then =
                        Then(
                            time = bybitTime("transactionTime"),
                            description = text("{type}"),
                            identifiers = mapOf("Bybit transaction" to text("{id}")),
                            lines =
                                mapOf(
                                    "own" to
                                        LinePart(
                                            standing = LineIs.OWN,
                                            account = named("Bybit"),
                                            asset = bybitAsset("currency"),
                                            amount = text("{change}"),
                                        ),
                                    "other" to LinePart(standing = LineIs.CLAIMED, account = named("Bybit Derivatives")),
                                ),
                        ),
                ),
            ),
    )

internal val BYBIT_API: Strategy
    get() =
        Strategy(
            name = "Bybit",
            institution = "Bybit",
            api =
                Api(
                    url = "https://api.bybit.com",
                    connect =
                        Connect(
                            page = "https://www.bybit.com/app/user/api-management",
                            steps = listOf("Create a system-generated read-only API key.", "Paste the key and secret below."),
                        ),
                    headers = mapOf("X-BAPI-RECV-WINDOW" to "20000"),
                    pace = Pace(every = 250L),
                    auth =
                        Auth(
                            sign =
                                SignAuth(
                                    algorithm = SignAlgorithm.HMAC_SHA256,
                                    serverTime =
                                        ServerTime(
                                            path = "/v5/market/time",
                                            read = Value.Time(read = text("{time}"), formats = listOf("milliseconds")),
                                        ),
                                    message =
                                        listOf(
                                            SignPart.Text("{@millis}"),
                                            SignPart.Text("{@key}"),
                                            SignPart.Text("20000"),
                                            SignPart.Text("{@query}"),
                                        ),
                                    put =
                                        listOf(
                                            Placed(header = "X-BAPI-API-KEY", value = "{@key}"),
                                            Placed(header = "X-BAPI-TIMESTAMP", value = "{@millis}"),
                                        ),
                                    signature = Placement(header = "X-BAPI-SIGN"),
                                ),
                        ),
                ),
            requests =
                listOf(
                    bybitTransfer("deposits", "/v5/asset/deposit/query-record", "3", "fromAddress", "successAt", "milliseconds", false),
                    bybitTransfer(
                        "withdrawals",
                        "/v5/asset/withdraw/query-record",
                        "success",
                        "toAddress",
                        "createTime",
                        "milliseconds",
                        true,
                    ),
                    bybitTransfer(
                        "internal deposits",
                        "/v5/asset/deposit/query-internal-record",
                        "2",
                        "address",
                        "createdTime",
                        "seconds",
                        false,
                    ),
                    Request(
                        name = "spot",
                        path = "/v5/execution/list",
                        query = mapOf("category" to text("spot")),
                        items = "result.list",
                        window = bybitWindow(7, 720),
                        paging = bybitPaging(100),
                        ok = listOf(Condition(value = text("{retCode}"), isAny = listOf(text("0")))),
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{execType}"), isAny = listOf(text("Trade")), not = true)),
                                    then = Then(skip = text("Not a trade")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "base" to
                                                        Value.Cases(
                                                            read = text("{symbol}"),
                                                            cases =
                                                                listOf(
                                                                    Case(
                                                                        matches =
                                                                            "^(.+?)(USDT|USDC|USDE|BRL|BRZ|" +
                                                                                "BTC|DAI|ETH|EUR|GBP|MNT|PLN|TRY)$",
                                                                        gives = text("$1"),
                                                                    ),
                                                                ),
                                                        ),
                                                    "quote" to
                                                        Value.Cases(
                                                            read = text("{symbol}"),
                                                            cases =
                                                                listOf(
                                                                    Case(
                                                                        matches =
                                                                            "^(.+?)(USDT|USDC|USDE|BRL|BRZ|" +
                                                                                "BTC|DAI|ETH|EUR|GBP|MNT|PLN|TRY)$",
                                                                        gives = text("$2"),
                                                                    ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{side}"), isAny = listOf(text("Buy")))),
                                    then =
                                        Then(
                                            set = mapOf("baseAmount" to text("{execQty}"), "quoteAmount" to text("-{execValue}")),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{side}"), isAny = listOf(text("Sell")))),
                                    then =
                                        Then(
                                            set = mapOf("baseAmount" to text("-{execQty}"), "quoteAmount" to text("{execValue}")),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{feeCurrency}"), isAny = listOf(text("{base}")))),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "base" to LinePart(amount = sum(text("{baseAmount}"), text("-{execFee}"))),
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "base",
                                                            asset = bybitAsset("base"),
                                                            amount = text("{execFee}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{feeCurrency}"), isAny = listOf(text("{quote}")))),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "quote" to LinePart(amount = sum(text("{quoteAmount}"), text("-{execFee}"))),
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "quote",
                                                            asset = bybitAsset("quote"),
                                                            amount = text("{execFee}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{feeCurrency}"), blank = false),
                                            Condition(
                                                value = text("{feeCurrency}"),
                                                isAny = listOf(text("{base}"), text("{quote}")),
                                                not = true,
                                            ),
                                            Condition(value = text("{execFee}"), sign = Sign.POSITIVE),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "feeDebit" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Bybit"),
                                                            asset = bybitAsset("feeCurrency"),
                                                            amount = text("-{execFee}"),
                                                            exchanged = true,
                                                        ),
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "feeDebit",
                                                            asset = bybitAsset("feeCurrency"),
                                                            amount = text("{execFee}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = bybitTime("execTime"),
                                            description = text("{symbol}"),
                                            identifiers = mapOf("Bybit execution" to text("{execId}")),
                                            fillOf = mapOf("Bybit order" to text("{orderId}")),
                                            lines =
                                                mapOf(
                                                    "base" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Bybit"),
                                                            asset = bybitAsset("base"),
                                                            amount = text("{baseAmount}"),
                                                            exchanged = true,
                                                        ),
                                                    "quote" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Bybit"),
                                                            asset = bybitAsset("quote"),
                                                            amount = text("{quoteAmount}"),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "conversions",
                        path = "/v5/asset/exchange/query-convert-history",
                        items = "result.list",
                        paging = Paging(kind = PagingKind.OFFSET, send = "index", pages = true, size = 100, sizeParameter = "limit"),
                        ok = listOf(Condition(value = text("{retCode}"), isAny = listOf(text("0")))),
                        rules =
                            listOf(
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{exchangeStatus}"), isAny = listOf(text("success")), not = true),
                                        ),
                                    then = Then(skip = text("Not completed")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = bybitTime("createdAt"),
                                            description = text("Convert {fromCoin}/{toCoin}"),
                                            identifiers = mapOf("Bybit conversion" to text("{exchangeTxId}")),
                                            lines =
                                                mapOf(
                                                    "from" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Bybit"),
                                                            asset = bybitAsset("fromCoin"),
                                                            amount = text("-{fromAmount}"),
                                                            exchanged = true,
                                                        ),
                                                    "to" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Bybit"),
                                                            asset = bybitAsset("toCoin"),
                                                            amount = text("{toAmount}"),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "earn orders",
                        path = "/v5/earn/order",
                        query = mapOf("category" to text("FlexibleSaving")),
                        items = "result.list",
                        window = bybitWindow(7, 720),
                        paging = bybitPaging(100),
                        ok = listOf(Condition(value = text("{retCode}"), isAny = listOf(text("0")))),
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{status}"), isAny = listOf(text("Success")), not = true)),
                                    then = Then(skip = text("Not completed")),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{orderType}"), isAny = listOf(text("Redeem")))),
                                    then = Then(lines = mapOf("own" to LinePart(amount = text("{orderValue}")))),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = bybitTime("createdAt"),
                                            description = text("{orderType}"),
                                            identifiers = mapOf("Bybit earn order" to text("{orderId}")),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Bybit"),
                                                            asset = bybitAsset("coin"),
                                                            amount = text("-{orderValue}"),
                                                        ),
                                                    "other" to LinePart(standing = LineIs.CLAIMED, account = named("Bybit Earn")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "earn rewards",
                        path = "/v5/earn/yield",
                        query = mapOf("category" to text("FlexibleSaving")),
                        items = "result.list",
                        window = bybitWindow(7, 720),
                        paging = bybitPaging(100),
                        ok = listOf(Condition(value = text("{retCode}"), isAny = listOf(text("0")))),
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{status}"), isAny = listOf(text("Success")), not = true)),
                                    then = Then(skip = text("Not completed")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = bybitTime("createdAt"),
                                            description = text("Earn reward"),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Bybit"),
                                                            asset = bybitAsset("coin"),
                                                            amount = text("{amount}"),
                                                        ),
                                                    "other" to LinePart(standing = LineIs.CLAIMED, account = named("Bybit Earn Rewards")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    bybitDerivatives("linear"),
                    bybitDerivatives("inverse"),
                ),
        )
