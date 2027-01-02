package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.JsonBody
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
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

private val CRYPTO_COM_API_TIME = Value.Time(read = text("{create_time}"), formats = listOf("milliseconds"))

private val CRYPTO_COM_API_TRADE =
    CryptoComTrade(
        id = "{trade_id}",
        order = "{order_id}",
        time = CRYPTO_COM_API_TIME,
        side = "{side}",
        pair = "{instrument_name}",
        quantity = "{traded_quantity}",
        price = "{traded_price}",
        fee = "{fees}",
        feeAsset = "{fee_instrument_name}",
    )

private val CRYPTO_COM_API_ORDER =
    CryptoComOrder(
        number = "{order_id}",
        placed = CRYPTO_COM_API_TIME,
        side = "{side}",
        pair = "{instrument_name}",
        status = "{status}",
        quantity = "{quantity}",
        limit = "{limit_price}",
        attributes =
            mapOf(
                "Order type" to "{order_type}",
                "Time in force" to "{time_in_force}",
                "Client order id" to "{client_oid}",
                "Average price" to "{avg_price}",
            ),
    )

/** Trades and orders may each be asked for once a second. */
private const val CRYPTO_COM_HISTORY_INTERVAL_MILLIS = 1_000L

private val CRYPTO_COM_OK = listOf(Condition(value = text("{code}"), isAny = listOf(text("0"))))

/**
 * Trades and orders, seven days at a time. The exchange says it keeps six months, but it has answered for deposits years
 * older, so it is asked as far back as for those. Dates it calls invalid (40005) are passed over, as the newer ones come after.
 */
private val CRYPTO_COM_HISTORY_WINDOW =
    Window(
        from = "start_time",
        to = "end_time",
        days = 7,
        goBack = 2190,
        format = "milliseconds",
        skip = listOf(Condition(value = text("{code}"), isAny = listOf(text("40005")))),
    )

private val CRYPTO_COM_WALLET_WINDOW = Window(from = "start_ts", to = "end_ts", days = 90, goBack = 2190, format = "milliseconds")

/**
 * The newest [size] before [end], which the exchange leaves out, then those before the oldest of them. A millisecond is
 * added to ask for its own again, since fills of one order can share it.
 */
private fun cryptoComPaging(
    end: String,
    sizeParameter: String,
    size: Int,
) = Paging(
    kind = PagingKind.OLDEST,
    send = end,
    read = "create_time",
    formats = listOf("milliseconds"),
    add = 1L,
    size = size,
    sizeParameter = sizeParameter,
)

/** What the exchange holds of each coin, all of it, when it answers. */
private val CRYPTO_COM_HOLDINGS
    get() =
        Request(
            name = "private/user-balance",
            path = "/private/user-balance",
            method = "POST",
            items = "result.data[*].position_balances",
            ok = CRYPTO_COM_OK,
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time = Value.Time(read = text("{@responded}"), formats = listOf("iso")),
                                description = text("What the exchange holds"),
                                record = RecordKey(text("balances")),
                                allBalances = true,
                                lines =
                                    mapOf(
                                        "balance" to
                                            LinePart(
                                                standing = LineIs.BALANCE,
                                                account = named(CRYPTO_COM_EXCHANGE_ACCOUNT),
                                                asset = cryptoComAsset("{instrument_name}"),
                                                amount = text("{quantity}"),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )

/**
 * Crypto.com's exchange, whose requests are JSON bodies signed with the key's secret: the method, an id, the key, the
 * parameters sorted by name and the nonce. Everything is in one account, `Crypto.com Exchange`. A trade buys or sells its
 * pair's first asset for the second, at the price it gives, and its fee comes off in either. A withdrawal's fee
 * comes off on top of its amount. What the exchange holds now is asked for too, to check the balances against. A deposit
 * from the app, or a withdrawal to it, is between this account and `Crypto.com`, where the app's export has the other side:
 * the exchange calls it internal, or, before it did, names no network for it. A blockchain address is an account of its own,
 * named by its network.
 */
internal val CRYPTO_COM_EXCHANGE_API: Strategy
    get() =
        Strategy(
            name = "Crypto.com Exchange",
            institution = "Crypto.com",
            api =
                Api(
                    url = "https://api.crypto.com/exchange/v1",
                    json = JsonBody(params = "params"),
                    connect =
                        Connect(
                            page = "https://exchange.crypto.com/settings/api-management",
                            steps =
                                listOf(
                                    "Open the Crypto.com Exchange management page and sign in.",
                                    "Create an API key that can only read: don't let it withdraw or trade.",
                                    "Paste its API key and its secret key below.",
                                ),
                        ),
                    auth =
                        Auth(
                            sign =
                                SignAuth(
                                    algorithm = SignAlgorithm.HMAC_SHA256,
                                    message = listOf(SignPart.Text("{@name}{@nonce}{@key}{@params}{@nonce}")),
                                    put =
                                        listOf(
                                            Placed(form = "id", value = "{@nonce}"),
                                            Placed(form = "method", value = "{@name}"),
                                            Placed(form = "api_key", value = "{@key}"),
                                            Placed(form = "nonce", value = "{@nonce}"),
                                        ),
                                    signature = Placement(form = "sig"),
                                ),
                        ),
                ),
            requests =
                listOf(
                    Request(
                        name = "private/get-trades",
                        path = "/private/get-trades",
                        method = "POST",
                        items = "result.data",
                        ok = CRYPTO_COM_OK,
                        window = CRYPTO_COM_HISTORY_WINDOW,
                        paging = cryptoComPaging(end = "end_time", sizeParameter = "limit", size = 100),
                        every = CRYPTO_COM_HISTORY_INTERVAL_MILLIS,
                        rules =
                            cryptoComTradeRules(CRYPTO_COM_API_TRADE),
                    ),
                    Request(
                        name = "private/get-order-history",
                        path = "/private/get-order-history",
                        method = "POST",
                        items = "result.data",
                        ok = CRYPTO_COM_OK,
                        window = CRYPTO_COM_HISTORY_WINDOW,
                        paging = cryptoComPaging(end = "end_time", sizeParameter = "limit", size = 100),
                        every = CRYPTO_COM_HISTORY_INTERVAL_MILLIS,
                        rules =
                            listOf(cryptoComOrderRule(CRYPTO_COM_API_ORDER)),
                    ),
                    Request(
                        name = "private/get-deposit-history",
                        path = "/private/get-deposit-history",
                        method = "POST",
                        items = "result.deposit_list",
                        ok = CRYPTO_COM_OK,
                        window = CRYPTO_COM_WALLET_WINDOW,
                        paging = cryptoComPaging(end = "end_ts", sizeParameter = "page_size", size = 200),
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{create_time}"), formats = listOf("milliseconds")),
                                            description = text("Deposit of {currency}"),
                                            identifiers =
                                                mapOf(
                                                    "Crypto.com deposit id" to text("{id}"),
                                                    "Blockchain transaction" to text("{txid}"),
                                                ),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named(CRYPTO_COM_EXCHANGE_ACCOUNT),
                                                            asset = cryptoComAsset("{currency}"),
                                                            amount = text("{amount}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "From the app",
                                    conditions = listOf(Condition(value = text("{address}"), isAny = listOf(text("INTERNAL_DEPOSIT")))),
                                    then =
                                        Then(
                                            lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Crypto.com"))),
                                        ),
                                ),
                                Rule(
                                    name = "From the app, from before the exchange named it",
                                    conditions = listOf(Condition(value = text("{network_id}"), blank = true)),
                                    then =
                                        Then(
                                            lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Crypto.com"))),
                                        ),
                                ),
                                Rule(
                                    name = "From a blockchain address",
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
                                                                                text("{network_id}:{source_address}"),
                                                                                text("{source_address}"),
                                                                            ),
                                                                    ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "private/get-withdrawal-history",
                        path = "/private/get-withdrawal-history",
                        method = "POST",
                        items = "result.withdrawal_list",
                        ok = CRYPTO_COM_OK,
                        window = CRYPTO_COM_WALLET_WINDOW,
                        paging = cryptoComPaging(end = "end_ts", sizeParameter = "page_size", size = 200),
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{create_time}"), formats = listOf("milliseconds")),
                                            description = text("Withdrawal of {currency}"),
                                            identifiers =
                                                mapOf(
                                                    "Crypto.com withdrawal id" to text("{id}"),
                                                    "Blockchain transaction" to text("{txid}"),
                                                ),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named(CRYPTO_COM_EXCHANGE_ACCOUNT),
                                                            asset = cryptoComAsset("{currency}"),
                                                            amount = sum(text("-{amount}"), firstOf(text("-{fee}"), text("0"))),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "To the app",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{address}"), isAny = listOf(text("INTERNAL_WITHDRAWAL"))),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account = named("Crypto.com"),
                                                            amount = text("{amount}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "To the app, from before the exchange named it",
                                    conditions = listOf(Condition(value = text("{network_id}"), blank = true)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account = named("Crypto.com"),
                                                            amount = text("{amount}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "To a blockchain address",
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
                                                                        name = firstOf(text("{network_id}:{address}"), text("{address}")),
                                                                    ),
                                                                ),
                                                            amount = text("{amount}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "The fee for withdrawing",
                                    conditions = listOf(Condition(value = text("{fee}"), matches = "^[0.]*$", not = true)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("{fee}")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    CRYPTO_COM_HOLDINGS,
                ),
        )
