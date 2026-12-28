package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.Encoding
import com.moneymanager.domain.model.rules.JwtAlgorithm
import com.moneymanager.domain.model.rules.JwtAuth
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

private fun exchangeAsset(
    provider: String,
    field: String,
): AssetPart = AssetPart(ids = mapOf("$provider asset code" to text("{$field}")))

private fun krakenCode(field: String): Value =
    Value.Cases(
        read = text("{$field}"),
        cases =
            listOf(
                Case(matches = """^X?XBT(?:\.[FSM])?$""", gives = text("BTC")),
                Case(matches = """^X(ETH|LTC|XRP|XMR|ETC|ZEC)(?:\.[FSM])?$""", gives = text("$1")),
                Case(matches = "^Z(USD|EUR|GBP|CAD|JPY|CHF|AUD)$", gives = text("$1")),
                Case(matches = """^(.+?)\.[FSM]$""", gives = text("$1")),
                Case(matches = "^(.+)$", gives = text("$1")),
            ),
    )

private fun krakenAsset(field: String): AssetPart = AssetPart(ids = mapOf("Kraken asset code" to krakenCode(field)))

private val KRAKEN_WINDOW = Window(from = "start", to = "end", days = 90, goBack = 5000, format = "seconds")
private val KRAKEN_PAGING = Paging(kind = PagingKind.OFFSET, send = "ofs", size = 50)
private val KRAKEN_OK = listOf(Condition(value = text("{error[*]}"), blank = true))

internal val KRAKEN_API: Strategy
    get() =
        Strategy(
            name = "Kraken",
            institution = "Kraken",
            api =
                Api(
                    url = "https://api.kraken.com",
                    formParameters = true,
                    pace = Pace(every = 6200L, tries = 6),
                    connect =
                        Connect(
                            page = "https://pro.kraken.com/app/settings/api",
                            steps = listOf("Create a read-only key with query funds, trade and ledger permissions."),
                        ),
                    auth =
                        Auth(
                            sign =
                                SignAuth(
                                    algorithm = SignAlgorithm.HMAC_SHA512,
                                    secretIs = Encoding.BASE64,
                                    encoding = Encoding.BASE64,
                                    message =
                                        listOf(
                                            SignPart.Text("{@path}"),
                                            SignPart.Sha256(listOf(SignPart.Text("{@nonce}"), SignPart.Text("{@body}"))),
                                        ),
                                    put = listOf(Placed(header = "API-Key", value = "{@key}"), Placed(form = "nonce", value = "{@nonce}")),
                                    signature = Placement(header = "API-Sign"),
                                ),
                        ),
                ),
            requests =
                listOf(
                    Request(
                        name = "deposit status",
                        path = "/0/private/DepositStatus",
                        method = "POST",
                        items = "result",
                        ok = listOf(Condition(value = text("{error[*]}"), blank = true)),
                    ),
                    Request(
                        name = "withdrawal status",
                        path = "/0/private/WithdrawStatus",
                        method = "POST",
                        items = "result",
                        ok = listOf(Condition(value = text("{error[*]}"), blank = true)),
                    ),
                    Request(
                        name = "ledger",
                        path = "/0/private/Ledgers",
                        items = "result.ledger[*]",
                        method = "POST",
                        window = KRAKEN_WINDOW,
                        paging = KRAKEN_PAGING,
                        ok = KRAKEN_OK,
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{time}"), formats = listOf("seconds")),
                                            description = firstOf(text("{type} {asset}"), text("Kraken ledger {asset}")),
                                            attributes = mapOf("Kraken reported asset" to text("{asset}")),
                                            identifiers =
                                                mapOf(
                                                    "Kraken ledger" to text("{@key}"),
                                                    "Blockchain transaction" to
                                                        firstOf(
                                                            text("{@deposit status[refid=refid].txid}"),
                                                            text("{@withdrawal status[refid=refid].txid}"),
                                                        ),
                                                ),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Kraken"),
                                                            asset = krakenAsset("asset"),
                                                            amount = sum(text("{amount}"), firstOf(text("-{fee}"), text("0"))),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{type}"), isAny = listOf(text("trade")), not = true)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name =
                                                                            firstOf(
                                                                                text("{@deposit status[refid=refid].info}"),
                                                                                text("{@withdrawal status[refid=refid].info}"),
                                                                            ),
                                                                    ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "A fee, or one given back with a withdrawal that failed",
                                    conditions = listOf(Condition(value = text("{fee}"), matches = "[1-9]")),
                                    then =
                                        Then(
                                            lines = mapOf("fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("{fee}"))),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{asset}"), matches = "^[^.]+$"),
                                            Condition(value = text("{balance}"), blank = false),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "balance" to
                                                        LinePart(
                                                            standing = LineIs.BALANCE,
                                                            account = named("Kraken"),
                                                            asset = krakenAsset("asset"),
                                                            amount = text("{balance}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{type}"), isAny = listOf(text("trade")))),
                                    then = Then(record = RecordKey(text("{refid}")), lines = mapOf("own" to LinePart(exchanged = true))),
                                ),
                            ),
                    ),
                    Request(
                        name = "trades",
                        path = "/0/private/TradesHistory",
                        items = "result.trades[*]",
                        method = "POST",
                        window = KRAKEN_WINDOW,
                        paging = KRAKEN_PAGING,
                        ok = KRAKEN_OK,
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{@key}"), isAny = listOf(text("{@ledger[*].refid}")))),
                                    then = Then(skip = text("Settled amounts are in the ledger")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "base" to
                                                        Value.Cases(
                                                            read = text("{pair}"),
                                                            cases =
                                                                listOf(
                                                                    Case(
                                                                        matches =
                                                                            "^(.+?)(XXBT|XETH|ZUSD|ZEUR|ZGBP|" +
                                                                                "ZCAD|ZJPY|ZCHF|ZAUD|PYUSD|USDT|" +
                                                                                "USDC|USDG|RLUSD|TUSD|EURT|DAI|XBT|BTC|ETH|USD|EUR|GBP)$",
                                                                        gives = text("$1"),
                                                                    ),
                                                                ),
                                                        ),
                                                    "quote" to
                                                        Value.Cases(
                                                            read = text("{pair}"),
                                                            cases =
                                                                listOf(
                                                                    Case(
                                                                        matches =
                                                                            "^(.+?)(XXBT|XETH|ZUSD|ZEUR|ZGBP|" +
                                                                                "ZCAD|ZJPY|ZCHF|ZAUD|PYUSD|USDT|" +
                                                                                "USDC|USDG|RLUSD|TUSD|EURT|DAI|XBT|BTC|ETH|USD|EUR|GBP)$",
                                                                        gives = text("$2"),
                                                                    ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{type}"), isAny = listOf(text("buy")))),
                                    then = Then(set = mapOf("base amount" to text("{vol}"), "quote amount" to text("-{cost}"))),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{type}"), isAny = listOf(text("sell")))),
                                    then = Then(set = mapOf("base amount" to text("-{vol}"), "quote amount" to text("{cost}"))),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{time}"), formats = listOf("seconds")),
                                            description = text("{type} {pair}"),
                                            identifiers = mapOf("Kraken trade" to text("{@key}")),
                                            fillOf = mapOf("Kraken order" to text("{ordertxid}")),
                                            lines =
                                                mapOf(
                                                    "base" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Kraken"),
                                                            asset = krakenAsset("base"),
                                                            amount = text("{base amount}"),
                                                            exchanged = true,
                                                        ),
                                                    "quote" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Kraken"),
                                                            asset = krakenAsset("quote"),
                                                            amount = text("{quote amount}"),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                ),
        )

internal val COINBASE_API: Strategy
    get() =
        Strategy(
            name = "Coinbase",
            institution = "Coinbase",
            api =
                Api(
                    url = "https://api.coinbase.com",
                    pace = Pace(every = 400L),
                    connect =
                        Connect(
                            page = "https://portal.cdp.coinbase.com/projects/api-keys",
                            steps = listOf("Create a secret API key with View permission."),
                        ),
                    auth =
                        Auth(
                            jwt =
                                JwtAuth(
                                    algorithm = JwtAlgorithm.DETECT,
                                    header = mapOf("kid" to "{@key}", "nonce" to "{@nonce}"),
                                    claims =
                                        mapOf(
                                            "iss" to "cdp",
                                            "sub" to "{@key}",
                                            "nbf" to "{@seconds}",
                                            "exp" to "{@expires}",
                                            "uri" to "{@method} {@host}{@path}",
                                        ),
                                ),
                        ),
                ),
            requests =
                listOf(
                    Request(
                        name = "wallets",
                        path = "/v2/accounts",
                        items = "data",
                        paging =
                            Paging(
                                kind = PagingKind.TOKEN,
                                send = "starting_after",
                                read = "{pagination.next_starting_after}",
                                size = 100,
                                sizeParameter = "limit",
                            ),
                    ),
                    Request(
                        name = "transactions",
                        forEach = "wallets",
                        path = "/v2/accounts/{@wallets.id}/transactions",
                        items = "data",
                        query = mapOf("order" to text("desc")),
                        paging =
                            Paging(
                                kind = PagingKind.TOKEN,
                                send = "starting_after",
                                read = "{pagination.next_starting_after}",
                                size = 100,
                                sizeParameter = "limit",
                            ),
                        rules =
                            listOf(
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{status}"), isAny = listOf(text("completed")), not = true),
                                        ),
                                    then = Then(skip = text("Not completed")),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{advanced_trade_fill.commission}"), sign = Sign.POSITIVE)),
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "quote" to
                                                        Value.Cases(
                                                            read = text("{advanced_trade_fill.product_id}"),
                                                            cases = listOf(Case(matches = "^.*-(.+)$", gives = text("$1"))),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{amount.currency}"), isAny = listOf(text("{quote}")))),
                                    then = Then(set = mapOf("commission" to text("{advanced_trade_fill.commission}"))),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{created_at}"), formats = listOf("iso")),
                                            description = firstOf(text("{details.title}"), text("{type}")),
                                            identifiers =
                                                mapOf(
                                                    "Coinbase transaction" to text("{id}"),
                                                    "Blockchain transaction" to text("{network.hash}"),
                                                ),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Coinbase"),
                                                            asset = exchangeAsset("Coinbase", "amount.currency"),
                                                            amount =
                                                                sum(
                                                                    text("{amount.amount}"),
                                                                    firstOf(text("-{commission}"), text("0")),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{type}"),
                                                isAny =
                                                    listOf(
                                                        text("trade"),
                                                        text("buy"),
                                                        text("sell"),
                                                        text("retail_simple_dust"),
                                                        text("advanced_trade_fill"),
                                                    ),
                                            ),
                                        ),
                                    then =
                                        Then(
                                            record =
                                                RecordKey(
                                                    firstOf(
                                                        text("{trade.id}"),
                                                        text("{buy.id}"),
                                                        text("{sell.id}"),
                                                        text("{advanced_trade_fill.order_id}"),
                                                    ),
                                                ),
                                            lines = mapOf("own" to LinePart(exchanged = true)),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{type}"),
                                                isAny =
                                                    listOf(
                                                        text("trade"),
                                                        text("buy"),
                                                        text("sell"),
                                                        text("retail_simple_dust"),
                                                        text("advanced_trade_fill"),
                                                    ),
                                                not = true,
                                            ),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name =
                                                                            firstOf(
                                                                                text("{network.network_name}:{to.address}"),
                                                                                text("{to.address}"),
                                                                            ),
                                                                    ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{type}"), isAny = listOf(text("buy"), text("sell"))),
                                            Condition(value = text("{native_amount.currency}"), blank = false),
                                            Condition(
                                                value = text("{native_amount.currency}"),
                                                isAny = listOf(text("{amount.currency}")),
                                                not = true,
                                            ),
                                            Condition(
                                                value =
                                                    firstOf(
                                                        text("{@transactions[trade.id=trade.id].amount.currency}"),
                                                        text("{@transactions[buy.id=buy.id].amount.currency}"),
                                                        text("{@transactions[sell.id=sell.id].amount.currency}"),
                                                    ),
                                                isAny = listOf(text("{native_amount.currency}")),
                                                not = true,
                                            ),
                                        ),
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "native amount" to
                                                        Value.Cases(
                                                            read = text("{native_amount.amount}"),
                                                            cases = listOf(Case(matches = "^[+-]?(.+)$", gives = text("$1"))),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{native amount}"), blank = false),
                                            Condition(value = text("{amount.amount}"), sign = Sign.POSITIVE),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "funding" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account = named("Coinbase Payment Methods"),
                                                            asset = exchangeAsset("Coinbase", "native_amount.currency"),
                                                            amount = text("-{native amount}"),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{native amount}"), blank = false),
                                            Condition(value = text("{amount.amount}"), sign = Sign.NEGATIVE),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "funding" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account = named("Coinbase Payment Methods"),
                                                            asset = exchangeAsset("Coinbase", "native_amount.currency"),
                                                            amount = text("{native amount}"),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{commission}"), sign = Sign.POSITIVE)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("{commission}")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                ),
        )

internal val REVOLUT_X_API: Strategy
    get() =
        Strategy(
            name = "Revolut X",
            institution = "Revolut X",
            api =
                Api(
                    url = "https://revx.revolut.com/api",
                    pace = Pace(every = 2000L),
                    connect =
                        Connect(
                            page = "https://exchange.revolut.com/account/api-keys",
                            steps =
                                listOf(
                                    "Generate an Ed25519 key pair. Add the public key with read-only " +
                                        "access and supply the private key below.",
                                ),
                        ),
                    auth =
                        Auth(
                            sign =
                                SignAuth(
                                    algorithm = SignAlgorithm.ED25519,
                                    encoding = Encoding.BASE64,
                                    message =
                                        listOf(
                                            SignPart.Text("{@nonce}"),
                                            SignPart.Text("{@method}"),
                                            SignPart.Text("{@path}"),
                                            SignPart.Text("{@query}"),
                                        ),
                                    put =
                                        listOf(
                                            Placed(header = "X-Revx-API-Key", value = "{@key}"),
                                            Placed(header = "X-Revx-Timestamp", value = "{@nonce}"),
                                        ),
                                    signature = Placement(header = "X-Revx-Signature"),
                                ),
                        ),
                ),
            requests =
                listOf(
                    Request(
                        name = "trades",
                        path = "/1.0/transactions",
                        items = "data",
                        query = mapOf("types" to text("buy,sell")),
                        window = Window(from = "start_date", to = "end_date", days = 30, goBack = 1095),
                        paging =
                            Paging(
                                kind = PagingKind.TOKEN,
                                send = "cursor",
                                read = "{metadata.next_cursor}",
                                size = 100,
                                sizeParameter = "limit",
                            ),
                        rules =
                            listOf(
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{status}"),
                                                isAny = listOf(text("completed"), text("failed"), text("reverted")),
                                                not = true,
                                            ),
                                        ),
                                    then = Then(skip = text("Not completed")),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{status}"),
                                                isAny = listOf(text("failed"), text("reverted")),
                                            ),
                                        ),
                                    then = Then(void = text("{status}")),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{created_date}"), formats = listOf("milliseconds")),
                                            description = text("{type}"),
                                            identifiers = mapOf("Revolut X transaction" to text("{id}")),
                                            lines =
                                                mapOf(
                                                    "from" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Revolut X"),
                                                            asset = exchangeAsset("Revolut X", "source.currency"),
                                                            amount = text("-{source.amount}"),
                                                            exchanged = true,
                                                        ),
                                                    "to" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Revolut X"),
                                                            asset = exchangeAsset("Revolut X", "destination.currency"),
                                                            amount = text("{destination.amount}"),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "movements",
                        path = "/1.0/transactions",
                        items = "data",
                        query = mapOf("types" to text("receive,reward,un_stake,send,stake")),
                        window = Window(from = "start_date", to = "end_date", days = 30, goBack = 1095),
                        paging =
                            Paging(
                                kind = PagingKind.TOKEN,
                                send = "cursor",
                                read = "{metadata.next_cursor}",
                                size = 100,
                                sizeParameter = "limit",
                            ),
                        rules =
                            listOf(
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{status}"),
                                                isAny = listOf(text("completed"), text("failed"), text("reverted")),
                                                not = true,
                                            ),
                                        ),
                                    then = Then(skip = text("Not completed")),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{status}"),
                                                isAny = listOf(text("failed"), text("reverted")),
                                            ),
                                        ),
                                    then = Then(void = text("{status}")),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{type}"), isAny = listOf(text("send"), text("stake"))),
                                            Condition(
                                                value = text("{source.account.type}"),
                                                isAny = listOf(text("revolut_x")),
                                                not = true,
                                            ),
                                            Condition(
                                                value = text("{destination.account.type}"),
                                                isAny = listOf(text("revolut_x")),
                                                not = true,
                                            ),
                                        ),
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "amount" to text("-{source.amount}"),
                                                    "coin" to text("{source.currency}"),
                                                    "far" to text("{destination.account.type}"),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{type}"),
                                                isAny = listOf(text("receive"), text("reward"), text("un_stake")),
                                            ),
                                            Condition(
                                                value = text("{source.account.type}"),
                                                isAny = listOf(text("revolut_x")),
                                                not = true,
                                            ),
                                            Condition(
                                                value = text("{destination.account.type}"),
                                                isAny = listOf(text("revolut_x")),
                                                not = true,
                                            ),
                                        ),
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "amount" to text("{destination.amount}"),
                                                    "coin" to text("{destination.currency}"),
                                                    "far" to text("{source.account.type}"),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{destination.account.type}"), isAny = listOf(text("revolut_x"))),
                                        ),
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "amount" to text("{destination.amount}"),
                                                    "coin" to text("{destination.currency}"),
                                                    "far" to text("{source.account.type}"),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{source.account.type}"), isAny = listOf(text("revolut_x"))),
                                            Condition(
                                                value = text("{destination.account.type}"),
                                                isAny = listOf(text("revolut_x")),
                                                not = true,
                                            ),
                                        ),
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "amount" to text("-{source.amount}"),
                                                    "coin" to text("{source.currency}"),
                                                    "far" to text("{destination.account.type}"),
                                                ),
                                        ),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{created_date}"), formats = listOf("milliseconds")),
                                            description = text("{type}"),
                                            identifiers = mapOf("Revolut X transaction" to text("{id}")),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Revolut X"),
                                                            asset = exchangeAsset("Revolut X", "coin"),
                                                            amount = text("{amount}"),
                                                        ),
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name =
                                                                            Value.Cases(
                                                                                read = text("{far}"),
                                                                                cases =
                                                                                    listOf(
                                                                                        Case(
                                                                                            matches = "^revolut$",
                                                                                            gives = text("Revolut"),
                                                                                        ),
                                                                                    ),
                                                                            ),
                                                                    ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    conditions =
                                        listOf(
                                            Condition(value = text("{type}"), isAny = listOf(text("stake"), text("un_stake"))),
                                        ),
                                    then = Then(lines = mapOf("other" to LinePart(account = named("Revolut X Staking")))),
                                ),
                                Rule(
                                    conditions = listOf(Condition(value = text("{type}"), isAny = listOf(text("reward")))),
                                    then = Then(lines = mapOf("other" to LinePart(account = named("Revolut X Staking Rewards")))),
                                ),
                            ),
                    ),
                ),
        )
