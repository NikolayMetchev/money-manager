package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.JsonBody
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.OrderPart
import com.moneymanager.domain.model.rules.Placed
import com.moneymanager.domain.model.rules.Placement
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

// What the exchange took as its fee, which it signs either way: it comes off the side of the trade in its asset.
private val CRYPTO_COM_FEE_PAID =
    Value.Cases(
        read = text("{fees}"),
        cases = listOf(Case(matches = "^-?(.+)$", gives = text("-$1"))),
    )

/**
 * Crypto.com's exchange, whose requests are JSON bodies signed with the key's secret: the method, an id, the key, the
 * parameters sorted by name and the nonce. Everything is in one account, `Crypto.com Exchange`. A trade buys or sells its
 * pair's first asset for the second, at the price it gives, and its fee comes off in either. Trades and orders go back the
 * six months the exchange keeps, seven days at a time; deposits and withdrawals six years, ninety days at a time. A deposit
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
                        ok = listOf(Condition(value = text("{code}"), isAny = listOf(text("0")))),
                        window = Window(from = "start_time", to = "end_time", days = 7, goBack = 180, format = "milliseconds"),
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{create_time}"), formats = listOf("milliseconds")),
                                            description = text("{side} {instrument_name}"),
                                            identifiers = mapOf("Crypto.com trade id" to text("{trade_id}")),
                                            fillOf = mapOf("Crypto.com order number" to text("{order_id}")),
                                            lines =
                                                mapOf(
                                                    "base" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Crypto.com Exchange"),
                                                            exchanged = true,
                                                            asset =
                                                                AssetPart(
                                                                    ids =
                                                                        mapOf(
                                                                            "Crypto.com asset code" to
                                                                                Value.Cases(
                                                                                    read = text("{instrument_name}"),
                                                                                    cases =
                                                                                        listOf(
                                                                                            Case(matches = "^([^_]+)_", gives = text("$1")),
                                                                                        ),
                                                                                ),
                                                                        ),
                                                                ),
                                                        ),
                                                    "quote" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account = named("Crypto.com Exchange"),
                                                            exchanged = true,
                                                            asset =
                                                                AssetPart(
                                                                    ids =
                                                                        mapOf(
                                                                            "Crypto.com asset code" to
                                                                                Value.Cases(
                                                                                    read = text("{instrument_name}"),
                                                                                    cases =
                                                                                        listOf(
                                                                                            Case(matches = "_([^_]+)$", gives = text("$1")),
                                                                                        ),
                                                                                ),
                                                                        ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "A purchase paying its fee in what it buys",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{side}"), matches = "(?i)^buy$"),
                                            Condition(
                                                value = text("{instrument_name} {fee_instrument_name}"),
                                                matches = """^([^_]+)_\S+ \1$""",
                                            ),
                                        ),
                                    then =
                                        Then(
                                            lines = mapOf("base" to LinePart(amount = sum(text("{traded_quantity}"), CRYPTO_COM_FEE_PAID))),
                                        ),
                                ),
                                Rule(
                                    name = "A purchase paying its fee in what it pays with",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{side}"), matches = "(?i)^buy$"),
                                            Condition(
                                                value = text("{instrument_name} {fee_instrument_name}"),
                                                matches = """^[^_]+_(\S+) \1$""",
                                            ),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "quote" to
                                                        LinePart(
                                                            amount =
                                                                sum(
                                                                    Value
                                                                        .Product(
                                                                            product =
                                                                                listOf(
                                                                                    text("-{traded_quantity}"),
                                                                                    text("{traded_price}"),
                                                                                ),
                                                                        ),
                                                                    CRYPTO_COM_FEE_PAID,
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "A sale paying its fee in what it sells",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{side}"), matches = "(?i)^sell$"),
                                            Condition(
                                                value = text("{instrument_name} {fee_instrument_name}"),
                                                matches = """^([^_]+)_\S+ \1$""",
                                            ),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "base" to LinePart(amount = sum(text("-{traded_quantity}"), CRYPTO_COM_FEE_PAID)),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "A sale paying its fee in what it receives",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{side}"), matches = "(?i)^sell$"),
                                            Condition(
                                                value = text("{instrument_name} {fee_instrument_name}"),
                                                matches = """^[^_]+_(\S+) \1$""",
                                            ),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "quote" to
                                                        LinePart(
                                                            amount =
                                                                sum(
                                                                    Value
                                                                        .Product(
                                                                            product =
                                                                                listOf(
                                                                                    text("{traded_quantity}"),
                                                                                    text("{traded_price}"),
                                                                                ),
                                                                        ),
                                                                    CRYPTO_COM_FEE_PAID,
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "A purchase",
                                    conditions = listOf(Condition(value = text("{side}"), matches = "(?i)^buy$")),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "base" to LinePart(amount = text("{traded_quantity}")),
                                                    "quote" to
                                                        LinePart(
                                                            amount =
                                                                Value
                                                                    .Product(
                                                                        product =
                                                                            listOf(
                                                                                text("-{traded_quantity}"),
                                                                                text("{traded_price}"),
                                                                            ),
                                                                    ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "A sale",
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "base" to LinePart(amount = text("-{traded_quantity}")),
                                                    "quote" to
                                                        LinePart(
                                                            amount =
                                                                Value
                                                                    .Product(
                                                                        product = listOf(text("{traded_quantity}"), text("{traded_price}")),
                                                                    ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "The exchange's fee, whichever way it signs it",
                                    conditions = listOf(Condition(value = text("{fees}"), matches = "^-?[0.]*$", not = true)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "base",
                                                            asset =
                                                                AssetPart(
                                                                    ids = mapOf("Crypto.com asset code" to text("{fee_instrument_name}")),
                                                                ),
                                                            amount =
                                                                Value.Cases(
                                                                    read = text("{fees}"),
                                                                    cases = listOf(Case(matches = "^-?(.+)$", gives = text("$1"))),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "private/get-order-history",
                        path = "/private/get-order-history",
                        method = "POST",
                        items = "result.data",
                        ok = listOf(Condition(value = text("{code}"), isAny = listOf(text("0")))),
                        window = Window(from = "start_time", to = "end_time", days = 7, goBack = 180, format = "milliseconds"),
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            attributes =
                                                mapOf(
                                                    "Order type" to text("{order_type}"),
                                                    "Time in force" to text("{time_in_force}"),
                                                    "Client order id" to text("{client_oid}"),
                                                    "Average price" to text("{avg_price}"),
                                                ),
                                            order =
                                                OrderPart(
                                                    number = mapOf("Crypto.com order number" to text("{order_id}")),
                                                    account = AccountPart(name = text("Crypto.com Exchange")),
                                                    placed = Value.Time(read = text("{create_time}"), formats = listOf("milliseconds")),
                                                    side =
                                                        Value.Cases(
                                                            read = text("{side}"),
                                                            cases =
                                                                listOf(
                                                                    Case(matches = "(?i)^buy$", gives = text("buy")),
                                                                    Case(matches = "(?i)^sell$", gives = text("sell")),
                                                                ),
                                                        ),
                                                    asset =
                                                        AssetPart(
                                                            ids =
                                                                mapOf(
                                                                    "Crypto.com asset code" to
                                                                        Value.Cases(
                                                                            read = text("{instrument_name}"),
                                                                            cases = listOf(Case(matches = "^([^_]+)_", gives = text("$1"))),
                                                                        ),
                                                                ),
                                                        ),
                                                    against =
                                                        AssetPart(
                                                            ids =
                                                                mapOf(
                                                                    "Crypto.com asset code" to
                                                                        Value.Cases(
                                                                            read = text("{instrument_name}"),
                                                                            cases = listOf(Case(matches = "_([^_]+)$", gives = text("$1"))),
                                                                        ),
                                                                ),
                                                        ),
                                                    state =
                                                        Value.Cases(
                                                            read = text("{status}"),
                                                            cases =
                                                                listOf(
                                                                    Case(matches = "^(NEW|PENDING|ACTIVE)$", gives = text("open")),
                                                                    Case(matches = "^FILLED$", gives = text("filled")),
                                                                    Case(matches = "^REJECTED$", gives = text("rejected")),
                                                                    Case(matches = "^(CANCELED|EXPIRED)$", gives = text("cancelled")),
                                                                ),
                                                        ),
                                                    quantity = text("{quantity}"),
                                                    limit = text("{limit_price}"),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "private/get-deposit-history",
                        path = "/private/get-deposit-history",
                        method = "POST",
                        items = "result.deposit_list",
                        ok = listOf(Condition(value = text("{code}"), isAny = listOf(text("0")))),
                        window = Window(from = "start_ts", to = "end_ts", days = 90, goBack = 2190, format = "milliseconds"),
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
                                                            account = named("Crypto.com Exchange"),
                                                            asset = AssetPart(ids = mapOf("Crypto.com asset code" to text("{currency}"))),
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
                        ok = listOf(Condition(value = text("{code}"), isAny = listOf(text("0")))),
                        window = Window(from = "start_ts", to = "end_ts", days = 90, goBack = 2190, format = "milliseconds"),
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
                                                            account = named("Crypto.com Exchange"),
                                                            asset = AssetPart(ids = mapOf("Crypto.com asset code" to text("{currency}"))),
                                                            amount = text("-{amount}"),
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
                                            lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Crypto.com"))),
                                        ),
                                ),
                                Rule(
                                    name = "To the app, from before the exchange named it",
                                    conditions = listOf(Condition(value = text("{network_id}"), blank = true)),
                                    then =
                                        Then(
                                            lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Crypto.com"))),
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
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                ),
        )
