package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.ExchangeAuth
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.sum
import com.moneymanager.domain.model.rules.text

/**
 * PayPal's activity download (`Download.CSV`, or a date range such as `2025-05-04-2026-05-03.CSV`), the current export and
 * the older one without its last five columns. Every row moves money into or out of the one account "PayPal", which holds a
 * balance in each currency, by its signed `Total` (the older export has only the `Amount`), as its `Balance` column moves.
 * PayPal's `Fees` go to PayPal's fee account, and whoever the row names paid or was paid the rest: the `Total` is usually
 * the `Amount`, the fee having come out of the other side's money, but where it is the `Amount` less the fee, the fee was
 * this account's. Times are the profile's, in the zone the `Time zone` column names by
 * abbreviation: an abbreviation is one offset, so BST is always an hour ahead.
 *
 * A payment funded by a card is two rows: the payment to whoever PayPal names, and a "General Credit Card Deposit" of the same
 * amount that names no card. So the deposit's payer is left unnamed, and the card's own statement, which says the money went
 * `PAYPAL *<merchant>`, fills it in: PayPal's account gives that way of writing it, so the card's claim is met by the deposit,
 * and the payment names the real payee and the currency paid. Until the card's statement is added the card's money waits on
 * Unidentified. Refunds go back to the card the same way, and money to and from a bank names no bank either. A currency
 * conversion is a row in each currency, in the same second: one trade on the PayPal account. PayPal's own corrections name
 * "PayPal" itself, which is PayPal the company, not the account.
 *
 * Authorisations, holds, orders, invoices and requests for money move nothing, and a refused card deposit didn't happen. The
 * older export lists every withdrawal to a bank twice, the row that moved the money and, seconds later, a `Completed` echo
 * that moved nothing; only that export lacks a Transaction ID.
 */
internal val PAYPAL_CSV: Strategy
    get() =
        Strategy(
            name = "PayPal CSV",
            institution = "PayPal",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Date",
                            "Time",
                            "Time zone",
                            "Name",
                            "Type",
                            "Status",
                            "Currency",
                            "Amount",
                            "Receipt ID",
                            "Balance",
                        ),
                    optional = listOf("Fees", "Total", "Exchange Rate", "Transaction ID", "Item Title"),
                ),
            rules =
                listOf(
                    Rule(
                        name = "Not a movement",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Type}"),
                                    isAny =
                                        listOf(
                                            text("General Authorisation"),
                                            text("Void of Authorisation"),
                                            text("Account Hold for Open Authorisation"),
                                            text("Reversal of General Account Hold"),
                                            text("Order"),
                                            text("Invoice Received"),
                                            text("Request Received"),
                                        ),
                                ),
                            ),
                        then = Then(skip = text("Moves nothing: {Type}")),
                    ),
                    Rule(
                        name = "The echo of a withdrawal",
                        conditions =
                            listOf(
                                Condition(value = text("{Type}"), isAny = listOf(text("General Withdrawal"))),
                                Condition(value = text("{Status}"), isAny = listOf(text("Completed"))),
                                Condition(value = text("{Transaction ID}"), blank = true),
                            ),
                        then =
                            Then(
                                skip =
                                    text(
                                        "The older export repeats a withdrawal once it completes, and " +
                                            "the repeat moves nothing",
                                    ),
                            ),
                    ),
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Date} {Time}"),
                                        formats = listOf("dd/MM/yyyy HH:mm:ss"),
                                        zone =
                                            Value.Cases(
                                                read = text("{Time zone}"),
                                                cases =
                                                    listOf(
                                                        Case(matches = "^GMT$", gives = text("UTC")),
                                                        Case(matches = "^BST$", gives = text("+01:00")),
                                                        Case(matches = "^CET$", gives = text("+01:00")),
                                                        Case(matches = "^CEST$", gives = text("+02:00")),
                                                        Case(matches = "^EST$", gives = text("-05:00")),
                                                        Case(matches = "^EDT$", gives = text("-04:00")),
                                                        Case(matches = "^CST$", gives = text("-06:00")),
                                                        Case(matches = "^CDT$", gives = text("-05:00")),
                                                        Case(matches = "^MST$", gives = text("-07:00")),
                                                        Case(matches = "^MDT$", gives = text("-06:00")),
                                                        Case(matches = "^PST$", gives = text("-08:00")),
                                                        Case(matches = "^PDT$", gives = text("-07:00")),
                                                        Case(matches = "^AEST$", gives = text("+10:00")),
                                                        Case(matches = "^AEDT$", gives = text("+11:00")),
                                                    ),
                                            ),
                                    ),
                                description = firstOf(text("{Name}"), text("{Type}")),
                                identifiers = mapOf("PayPal transaction id" to text("{Transaction ID}")),
                                attributes =
                                    mapOf(
                                        "PayPal type" to text("{Type}"),
                                        "PayPal status" to text("{Status}"),
                                        "Item" to text("{Item Title}"),
                                    ),
                                lines =
                                    mapOf(
                                        "balance" to
                                            LinePart(
                                                standing = LineIs.BALANCE,
                                                account = named("PayPal"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{Balance}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Refused",
                        conditions = listOf(Condition(value = text("{Status}"), isAny = listOf(text("Refused")))),
                        then = Then(void = text("PayPal refused it")),
                    ),
                    Rule(
                        name = "A currency conversion",
                        conditions =
                            listOf(
                                Condition(value = text("{Type}"), isAny = listOf(text("General Currency Conversion"))),
                            ),
                        then =
                            Then(
                                record = RecordKey(text("{Date} {Time} {Time zone} conversion")),
                                lines = mapOf("own" to LinePart(exchanged = true)),
                            ),
                    ),
                    Rule(
                        name = "A card or a bank, which the row doesn't name",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Type}"),
                                    isAny =
                                        listOf(
                                            text("General Credit Card Deposit"),
                                            text("General Credit Card Withdrawal"),
                                            text("General Withdrawal"),
                                            text("User Initiated Withdrawal"),
                                            text("Bank deposit to PayPal account"),
                                            text("Reversal of ACH Deposit"),
                                        ),
                                ),
                            ),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, amount = text("-{Amount}"))),
                            ),
                    ),
                    Rule(
                        name = "PayPal itself",
                        conditions = listOf(Condition(value = text("{Name}"), matches = """^PayPal(?: \(.*)?$""")),
                        then = Then(lines = mapOf("other" to LinePart(account = named("PayPal Adjustments")))),
                    ),
                    Rule(
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account =
                                                    described(
                                                        AccountPart(
                                                            name = text("PayPal"),
                                                            through =
                                                                listOf(
                                                                    "(?i)^(?:Refund: |Refund reversal: |Cancellation: " +
                                                                        """)?(?:[A-Z]{2,4}\*)?PAYPAL\s*\*\s*(.+?)(?:\s{2,}.*)?$""",
                                                                ),
                                                        ),
                                                    ),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = firstOf(text("{Total}"), text("{Amount}")),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "PayPal's fee",
                        conditions = listOf(Condition(value = text("{Fees}"), blank = false)),
                        then =
                            Then(
                                lines = mapOf("fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("-{Fees}"))),
                            ),
                    ),
                    Rule(
                        name = "Whoever the row names",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Type}"),
                                    isAny =
                                        listOf(
                                            text("General Currency Conversion"),
                                            text("General Credit Card Deposit"),
                                            text("General Credit Card Withdrawal"),
                                            text("General Withdrawal"),
                                            text("User Initiated Withdrawal"),
                                            text("Bank deposit to PayPal account"),
                                            text("Reversal of ACH Deposit"),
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
                                                account = described(AccountPart(name = firstOf(text("{Name}"), text("{Type}")))),
                                                amount = firstOf(sum(text("-{Total}"), text("{Fees}")), text("-{Amount}")),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )

/**
 * PayPal's Transaction Search, with a REST app's client id and secret, exchanged for a token before the download. It books to
 * the same account "PayPal" as the activity download, a balance in each currency it lists, asking for each currency's items
 * in windows of 31 days, the most PayPal allows, over the three years it keeps. An item's amount is what moved, and PayPal's
 * fee comes off the account on top of it. A currency conversion is an item in each currency, at the same moment: one trade. A
 * denied item didn't happen.
 */
internal val PAYPAL_API: Strategy
    get() =
        Strategy(
            name = "PayPal API",
            institution = "PayPal",
            api =
                Api(
                    url = "https://api-m.paypal.com",
                    connect =
                        Connect(
                            page = "https://developer.paypal.com/dashboard/applications/live",
                            steps =
                                listOf(
                                    "Open the PayPal Developer Dashboard and log in with your PayPal " +
                                        "account. Live REST apps need a PayPal business account " +
                                        "(upgrading a personal account is free).",
                                    "Under Apps & Credentials, switch to Live and create an app " +
                                        "(type: Merchant).",
                                    "In the app's features, tick Transaction Search and save. PayPal " +
                                        "can take a few hours to grant it.",
                                    "Copy the app's Client ID and Secret, paste them below and save.",
                                ),
                        ),
                    auth = Auth(exchange = ExchangeAuth(url = "/v1/oauth2/token")),
                ),
            requests =
                listOf(
                    Request(name = "balances", path = "/v1/reporting/balances", items = "balances"),
                    Request(
                        name = "transactions",
                        forEach = "balances",
                        path = "/v1/reporting/transactions",
                        query =
                            mapOf(
                                "transaction_currency" to text("{@balances.currency}"),
                                "fields" to text("all"),
                                "balance_affecting_records_only" to text("Y"),
                            ),
                        items = "transaction_details",
                        window = Window(from = "start_date", to = "end_date", days = 31, goBack = 1060),
                        paging =
                            Paging(
                                kind = PagingKind.OFFSET,
                                send = "page",
                                pages = true,
                                size = 500,
                                sizeParameter = "page_size",
                            ),
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            time =
                                                Value.Time(
                                                    read = text("{transaction_info.transaction_initiation_date}"),
                                                    formats = listOf("iso", "yyyy-MM-dd'T'HH:mm:ssZ"),
                                                ),
                                            description =
                                                firstOf(
                                                    text("{transaction_info.transaction_subject}"),
                                                    text("{payer_info.payer_name.alternate_full_name}"),
                                                ),
                                            identifiers = mapOf("PayPal transaction id" to text("{transaction_info.transaction_id}")),
                                            attributes =
                                                mapOf(
                                                    "PayPal event code" to text("{transaction_info.transaction_event_code}"),
                                                    "Payer email" to text("{payer_info.email_address}"),
                                                ),
                                            lines =
                                                mapOf(
                                                    "balance" to
                                                        LinePart(
                                                            standing = LineIs.BALANCE,
                                                            account = named("PayPal"),
                                                            asset =
                                                                AssetPart(
                                                                    currency = text("{transaction_info.ending_balance.currency_code}"),
                                                                ),
                                                            amount = text("{transaction_info.ending_balance.value}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Denied",
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{transaction_info.transaction_status}"),
                                                isAny = listOf(text("D")),
                                            ),
                                        ),
                                    then = Then(void = text("PayPal denied it")),
                                ),
                                Rule(
                                    name = "A currency conversion",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{transaction_info.transaction_event_code}"), matches = "^T02"),
                                        ),
                                    then =
                                        Then(
                                            record = RecordKey(text("{transaction_info.transaction_initiation_date} conversion")),
                                            lines = mapOf("own" to LinePart(exchanged = true)),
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
                                                            account = named("PayPal"),
                                                            asset =
                                                                AssetPart(
                                                                    currency = text("{transaction_info.transaction_amount.currency_code}"),
                                                                ),
                                                            amount =
                                                                sum(
                                                                    text("{transaction_info.transaction_amount.value}"),
                                                                    text("{transaction_info.fee_amount.value}"),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "PayPal's fee",
                                    conditions = listOf(Condition(value = text("{transaction_info.fee_amount.value}"), blank = false)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "own",
                                                            amount = text("-{transaction_info.fee_amount.value}"),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Whoever paid or was paid",
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{transaction_info.transaction_event_code}"),
                                                matches = "^T02",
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
                                                            account = named("{payer_info.payer_name.alternate_full_name}"),
                                                            amount = text("-{transaction_info.transaction_amount.value}"),
                                                        ),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                ),
        )
