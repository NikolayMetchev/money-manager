package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Settings
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

/** The columns of all three of Crypto.com's app exports. Older exports have no `Transaction Hash`. */
private val CRYPTO_COM_COLUMNS =
    listOf(
        "Timestamp (UTC)",
        "Transaction Description",
        "Currency",
        "Amount",
        "To Currency",
        "To Amount",
        "Native Currency",
        "Native Amount",
        "Native Amount (in USD)",
        "Transaction Kind",
    )
private val CRYPTO_COM_OPTIONAL = listOf("Transaction Hash")

/** When a row of any of Crypto.com's app exports happened. */
private val CRYPTO_COM_TIME =
    Value.Time(
        read = text("{Timestamp (UTC)}"),
        formats = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"),
        zone = text("UTC"),
    )

/** How the cash and crypto exports both identify a conversion between them, which each records. */
private val CRYPTO_COM_CONVERSION = text("{Timestamp (UTC)} {To Currency} {To Amount}")

/**
 * Crypto.com's card statement (`card_transactions_record_<date>.csv`). Every row is on the account "Crypto.com Card", in what
 * the card settled (`Native Amount`, signed). A merchant paid in another currency (`Currency`, `Amount`) is paid in that, and
 * the card exchanged its own for it. A top-up says only that money arrived ("GBP Deposit", or "GBP -> GBP" in older exports),
 * never from which wallet, so it is left for the wallet's record to fill in; a top-up from another currency ("TGBP -> GBP")
 * names the conversion that paid it. Anyone else is named by the description. The three exports share their columns: a card
 * file is known by its name, or by rows with no kind. The export has no id. A
 * row's time isn't one either: it is when the card was used in an export made that week, and when the shop charged it in a
 * later one, up to three days after. So it sets a matching window, by which two exports still list one payment.
 */
internal val CRYPTO_COM_CARD_CSV: Strategy
    get() =
        Strategy(
            name = "Crypto.com Card CSV",
            institution = "Crypto.com",
            settings = Settings(matchingWindow = 3),
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns = CRYPTO_COM_COLUMNS,
                    optional = CRYPTO_COM_OPTIONAL,
                    conditions =
                        listOf(
                            Condition(
                                value = text("{@file}"),
                                matches = "^(?:fiat|cash|crypto)_transactions_record_",
                                not = true,
                            ),
                            Condition(value = text("{Transaction Kind}"), blank = true),
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time = CRYPTO_COM_TIME,
                                description = text("{Transaction Description}"),
                                attributes =
                                    mapOf(
                                        "Transaction hash" to text("{Transaction Hash}"),
                                        "Worth in USD" to text("{Native Amount (in USD)}"),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com Card"),
                                                asset = AssetPart(currency = text("{Native Currency}")),
                                                amount = text("{Native Amount}"),
                                            ),
                                        "other" to LinePart(standing = LineIs.CLAIMED),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Paid in another currency",
                        conditions =
                            listOf(
                                Condition(value = text("{Currency}"), blank = false),
                                Condition(
                                    value = text("{Currency}"),
                                    isAny = listOf(text("{Native Currency}")),
                                    not = true,
                                ),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to LinePart(exchanged = true),
                                        "other" to
                                            LinePart(
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("-{Amount}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Anyone but a top-up",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Description}"),
                                    matches = """^(?:[A-Z]{3,5} Deposit|([A-Z]{3,5}) -> \1)$""",
                                    not = true,
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(account = named("{Transaction Description}")))),
                    ),
                ),
        )

/**
 * Crypto.com's cash export (`fiat_transactions_record_<date>.csv`, later `cash_transactions_record_<date>.csv`), on the account
 * "Crypto.com Cash". The kind says which way money moved, not the sign: a top-up of the card is positive but leaves the cash
 * for "Crypto.com Card". A bank deposit or withdrawal never says which bank, so it is left for the bank's record to fill in.
 * A purchase (`viban_purchase`, "GBP -> TGBP") exchanges cash for a coin in the account "Crypto.com", and a sale
 * (`crypto_viban`) the other way round; the crypto export records each too, and the two are one by their time and what was
 * received. A coin is passed on as Crypto.com's own code. A file is known by its name, or by its kinds.
 */
internal val CRYPTO_COM_CASH_CSV: Strategy
    get() =
        Strategy(
            name = "Crypto.com Cash CSV",
            institution = "Crypto.com",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns = CRYPTO_COM_COLUMNS,
                    optional = CRYPTO_COM_OPTIONAL,
                    conditions =
                        listOf(
                            Condition(
                                value = text("{@file}"),
                                matches = "^(?:card|crypto)_transactions_record_",
                                not = true,
                            ),
                            Condition(
                                value = firstOf(text("{Transaction Kind}"), text("{@file}")),
                                matches = "^(?:viban_|crypto_viban$|(?:fiat|cash)_transactions_record_)",
                            ),
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time = CRYPTO_COM_TIME,
                                description = text("{Transaction Description}"),
                                identifiers =
                                    mapOf(
                                        "Crypto.com cash row" to text("{Timestamp (UTC)} {Transaction Kind} {Currency} {Amount}"),
                                    ),
                                attributes =
                                    mapOf(
                                        "Crypto.com kind" to text("{Transaction Kind}"),
                                        "Transaction hash" to text("{Transaction Hash}"),
                                        "Worth in USD" to text("{Native Amount (in USD)}"),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A purchase",
                        conditions =
                            listOf(
                                Condition(value = text("{Transaction Kind}"), isAny = listOf(text("viban_purchase"))),
                            ),
                        then =
                            Then(
                                identifiers = mapOf("Crypto.com conversion" to CRYPTO_COM_CONVERSION),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com Cash"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("-{Amount}"),
                                                exchanged = true,
                                            ),
                                        "bought" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Crypto.com"),
                                                asset = AssetPart(ids = mapOf("Crypto.com asset code" to text("{To Currency}"))),
                                                amount = text("{To Amount}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A sale",
                        conditions =
                            listOf(
                                Condition(value = text("{Transaction Kind}"), isAny = listOf(text("crypto_viban"))),
                            ),
                        then =
                            Then(
                                identifiers = mapOf("Crypto.com conversion" to CRYPTO_COM_CONVERSION),
                                lines =
                                    mapOf(
                                        "sold" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Crypto.com"),
                                                asset = AssetPart(ids = mapOf("Crypto.com asset code" to text("{Currency}"))),
                                                amount = text("-{Amount}"),
                                                exchanged = true,
                                            ),
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com Cash"),
                                                asset = AssetPart(currency = text("{To Currency}")),
                                                amount = text("{To Amount}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A top-up of the card",
                        conditions =
                            listOf(
                                Condition(value = text("{Transaction Kind}"), isAny = listOf(text("viban_card_top_up"))),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com Cash"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("-{Amount}"),
                                            ),
                                        "other" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Crypto.com Card"),
                                                amount = text("{Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A bank deposit or withdrawal says nothing of the bank",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Kind}"),
                                    isAny = listOf(text("viban_deposit"), text("viban_withdrawal")),
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED))),
                    ),
                    Rule(
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com Cash"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Anyone else",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Kind}"),
                                    isAny =
                                        listOf(
                                            text("viban_purchase"),
                                            text("crypto_viban"),
                                            text("viban_deposit"),
                                            text("viban_withdrawal"),
                                        ),
                                    not = true,
                                ),
                            ),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("{Transaction Description}"))),
                            ),
                    ),
                ),
        )

/**
 * Crypto.com's crypto export (`crypto_transactions_record_<date>.csv`). Every coin is in the one account "Crypto.com", passed
 * on as Crypto.com's own code, and the amount is signed. A row giving a `To Currency` other than its own exchanges one for the
 * other there, except a purchase with cash (`viban_purchase`) and a sale for it (`crypto_viban_exchange`), whose cash side is
 * on "Crypto.com Cash": the cash export records those too, and the two are one by their time and what was received. A
 * conversion of small balances ("Convert Dust") or of a coin into its successor ("Balance Conversion") is a row for each coin,
 * all within a few seconds, and is one exchange. A lockup of CRO, a lock in a Supercharger and a staking reward come twice in
 * the same second, as `CRO Lockup` and `CRO Stake` (or `Supercharger Lockup` and `Supercharger Stake`): the second is skipped. Money
 * between the app and Crypto.com's exchange is with "Crypto.com Exchange"; anyone else is named by the description.
 */
internal val CRYPTO_COM_CRYPTO_CSV: Strategy
    get() =
        Strategy(
            name = "Crypto.com Crypto CSV",
            institution = "Crypto.com",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns = CRYPTO_COM_COLUMNS,
                    optional = CRYPTO_COM_OPTIONAL,
                    conditions = listOf(Condition(value = text("{@file}"), matches = "^crypto_transactions_record_")),
                ),
            rules =
                listOf(
                    Rule(
                        name = "A lockup's second name",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Description}"),
                                    matches = """^(?:CRO|Supercharger) Stake\b""",
                                ),
                            ),
                        then = Then(skip = text("The same as its Lockup row, in the same second")),
                    ),
                    Rule(
                        then =
                            Then(
                                time = CRYPTO_COM_TIME,
                                description = text("{Transaction Description}"),
                                identifiers =
                                    mapOf(
                                        "Crypto.com crypto row" to text("{Timestamp (UTC)} {Transaction Kind} {Currency} {Amount}"),
                                    ),
                                attributes =
                                    mapOf(
                                        "Crypto.com kind" to text("{Transaction Kind}"),
                                        "Transaction hash" to text("{Transaction Hash}"),
                                        "Worth" to text("{Native Amount}"),
                                        "Worth currency" to text("{Native Currency}"),
                                        "Worth in USD" to text("{Native Amount (in USD)}"),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A conversion of several coins",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Kind}"),
                                    matches = "^(?:dust_conversion|crypto_wallet_swap)_(?:debited|credited)$",
                                ),
                            ),
                        then =
                            Then(
                                record =
                                    RecordKey(
                                        key =
                                            Value.Cases(
                                                read = text("{Transaction Kind}"),
                                                cases =
                                                    listOf(
                                                        Case(
                                                            matches =
                                                                "^(dust_conversion|" +
                                                                    "crypto_wallet_swap)_",
                                                            gives = text("$1"),
                                                        ),
                                                    ),
                                            ),
                                        within = 5,
                                    ),
                                lines = mapOf("own" to LinePart(exchanged = true)),
                            ),
                    ),
                    Rule(
                        name = "A purchase with cash",
                        conditions =
                            listOf(
                                Condition(value = text("{Transaction Kind}"), isAny = listOf(text("viban_purchase"))),
                            ),
                        then =
                            Then(
                                identifiers = mapOf("Crypto.com conversion" to CRYPTO_COM_CONVERSION),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com"),
                                                asset = AssetPart(ids = mapOf("Crypto.com asset code" to text("{To Currency}"))),
                                                amount = text("{To Amount}"),
                                                exchanged = true,
                                            ),
                                        "paid" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Crypto.com Cash"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{Amount}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A sale for cash",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Kind}"),
                                    isAny = listOf(text("crypto_viban_exchange")),
                                ),
                            ),
                        then =
                            Then(
                                identifiers = mapOf("Crypto.com conversion" to CRYPTO_COM_CONVERSION),
                                lines =
                                    mapOf(
                                        "own" to LinePart(exchanged = true),
                                        "to" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Crypto.com Cash"),
                                                asset = AssetPart(currency = text("{To Currency}")),
                                                amount = text("{To Amount}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "An exchange of one coin for another",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Kind}"),
                                    isAny = listOf(text("viban_purchase"), text("crypto_viban_exchange")),
                                    not = true,
                                ),
                                Condition(value = text("{To Currency}"), blank = false),
                                Condition(value = text("{To Currency}"), isAny = listOf(text("{Currency}")), not = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to LinePart(exchanged = true),
                                        "to" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com"),
                                                asset = AssetPart(ids = mapOf("Crypto.com asset code" to text("{To Currency}"))),
                                                amount = text("{To Amount}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Between the app and the exchange",
                        conditions = listOf(Condition(value = text("{Transaction Description}"), matches = "App wallet")),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Crypto.com Exchange"))),
                            ),
                    ),
                    Rule(
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com"),
                                                asset = AssetPart(ids = mapOf("Crypto.com asset code" to text("{Currency}"))),
                                                amount = text("{Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Anyone else",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Kind}"),
                                    matches = "^(?:dust_conversion|crypto_wallet_swap)_(?:debited|credited)$",
                                    not = true,
                                ),
                                Condition(
                                    value = text("{To Currency}|{Currency}"),
                                    matches = """^(.+)\|(?!\1$)""",
                                    not = true,
                                ),
                            ),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("{Transaction Description}"))),
                            ),
                    ),
                ),
        )

/**
 * Crypto.com's older card statement, a workbook (`Card Transaction History.xlsx`), whose `Amount Processed` is signed and in
 * the card's currency, which the workbook never names: it is pounds. A merchant paid in another currency (`Currency`,
 * `Amount Requested`) is paid in that, and the card exchanged its own for it. The merchant is the card acceptor name without
 * the city and country padded after it, so a payment through Curve stays `CRV*<merchant>`, as Curve gives it. A row with no
 * card acceptor, or one that is only a country, and a load from outside (`LdExtDbCr`), is a top-up, which never says from where. A row
 * of nothing, a card checked for £0, moves nothing. Times are UTC. A row has no identifier: payments settled together share
 * their time and the balance after all of them, so two of one amount look alike.
 */
internal val CRYPTO_COM_CARD_EXCEL: Strategy
    get() =
        Strategy(
            name = "Crypto.com Card Excel",
            institution = "Crypto.com",
            recognise =
                Recognise(
                    kind = FileKind.EXCEL,
                    sheet = "Sheet1",
                    columns =
                        listOf(
                            "Transaction Date",
                            "Transaction Time",
                            "Service Abbreviation",
                            "Card Acceptor Name",
                            "Description",
                            "Merchant Category Code",
                            "Amount Processed",
                            "Available Balance",
                            "Currency",
                            "Amount Requested",
                        ),
                    conditions = listOf(Condition(value = text("{@file}"), matches = "Card Transaction History")),
                ),
            rules =
                listOf(
                    Rule(
                        name = "Nothing moved",
                        conditions =
                            listOf(
                                Condition(value = text("{Amount Processed}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{Amount Processed}"), sign = Sign.NEGATIVE, not = true),
                            ),
                        then = Then(skip = text("Moves nothing")),
                    ),
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Transaction Date} {Transaction Time}"),
                                        formats = listOf("MM/dd/yyyy HH:mm:ss", "yyyy-MM-dd HH:mm:ss"),
                                        zone = text("UTC"),
                                    ),
                                description =
                                    firstOf(
                                        Value.Cases(
                                            read = text("{Card Acceptor Name}"),
                                            cases = listOf(Case(matches = """^\s*(\S.*?)(?:\s{2,}.*)?$""", gives = text("$1"))),
                                        ),
                                        text("{Description}"),
                                    ),
                                attributes =
                                    mapOf(
                                        "Service" to text("{Service Abbreviation}"),
                                        "Merchant category code" to text("{Merchant Category Code}"),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Crypto.com Card"),
                                                asset = AssetPart(currency = text("GBP")),
                                                amount = text("{Amount Processed}"),
                                            ),
                                        "other" to LinePart(standing = LineIs.CLAIMED),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Paid in another currency",
                        conditions =
                            listOf(
                                Condition(value = text("{Currency}"), blank = false),
                                Condition(value = text("{Currency}"), isAny = listOf(text("GBP")), not = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to LinePart(exchanged = true),
                                        "other" to
                                            LinePart(
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("-{Amount Requested}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A merchant",
                        conditions =
                            listOf(
                                Condition(value = text("{Card Acceptor Name}"), blank = false),
                                Condition(value = text("{Card Acceptor Name}"), matches = """^\s*[A-Z]{3}\s*$""", not = true),
                                Condition(
                                    value = text("{Service Abbreviation}"),
                                    isAny = listOf(text("LdExtDbCr")),
                                    not = true,
                                ),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "other" to
                                            LinePart(
                                                account =
                                                    described(
                                                        AccountPart(
                                                            name =
                                                                Value.Cases(
                                                                    read = text("{Card Acceptor Name}"),
                                                                    cases =
                                                                        listOf(
                                                                            Case(
                                                                                matches =
                                                                                    """^\s*(\S.*?)(""" +
"""?:\s{2,}.*)?$""",
                                                                                gives = text("$1"),
                                                                            ),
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
