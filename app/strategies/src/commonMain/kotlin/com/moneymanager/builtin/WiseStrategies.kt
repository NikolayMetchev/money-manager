package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Challenge
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.GapKindPart
import com.moneymanager.domain.model.rules.GapPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.TokenAuth
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.sum
import com.moneymanager.domain.model.rules.text

/**
 * Wise's transaction history (`transaction-history.csv`). Each row has both sides, Source and Target, and `Direction` says
 * which is the person's Wise balance. Every row books to the one account "Wise", which holds a balance in each currency. A
 * conversion between two of its balances (the same name on both sides, in different currencies) is a trade inside it. What Wise
 * charges is paid to "TransferWise" and is a fee; Wise paying interest is "Wise Interest", so it is never the Wise account
 * itself. The history calls a card payment `CARD_TRANSACTION-n` where the balance statement and the API say `CARD-n`, so the
 * same payment in two exports is one event. It leaves out the interest that each monthly assets fee is charged on, which is
 * a gap for a person to fill in.
 */
internal val WISE_CSV: Strategy
    get() =
        Strategy(
            name = "Wise CSV",
            institution = "Wise",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "ID",
                            "Status",
                            "Direction",
                            "Created on",
                            "Finished on",
                            "Source fee amount",
                            "Source fee currency",
                            "Target fee amount",
                            "Target fee currency",
                            "Source name",
                            "Source amount (after fees)",
                            "Source currency",
                            "Target name",
                            "Target amount (after fees)",
                            "Target currency",
                            "Exchange rate",
                            "Reference",
                            "Batch",
                            "Created by",
                            "Category",
                            "Note",
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Created on}"),
                                        formats = listOf("yyyy-MM-dd HH:mm:ss"),
                                        zone = text("UTC"),
                                    ),
                                description =
                                    firstOf(
                                        text("{Reference}"),
                                        text("{Note}"),
                                        text("{Category}"),
                                        text("{Target name}"),
                                    ),
                                identifiers =
                                    mapOf(
                                        "Wise ID" to
                                            Value.Cases(
                                                read = text("{ID}"),
                                                cases =
                                                    listOf(
                                                        Case(matches = """^CARD_TRANSACTION-(\d+)$""", gives = text("CARD-$1")),
                                                        Case(matches = "^.+$", gives = text("$0")),
                                                    ),
                                            ),
                                    ),
                                attributes =
                                    mapOf(
                                        "Status" to text("{Status}"),
                                        "Direction" to text("{Direction}"),
                                        "Exchange rate" to text("{Exchange rate}"),
                                        "Bank's category" to text("{Category}"),
                                        "Notes" to text("{Note}"),
                                        "Created by" to text("{Created by}"),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Nothing moved",
                        conditions =
                            listOf(
                                Condition(value = text("{Source amount (after fees)}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{Target amount (after fees)}"), sign = Sign.POSITIVE, not = true),
                            ),
                        then = Then(skip = text("Moves nothing")),
                    ),
                    Rule(
                        name = "Interest the assets fee is charged on",
                        conditions = listOf(Condition(value = text("{ID}"), matches = "^ACCRUAL_CHARGE-")),
                        then = Then(gaps = listOf(GapPart(name = "Interest earned", kind = GapKindPart.EVENT))),
                    ),
                    Rule(
                        name = "Conversion between two balances",
                        conditions =
                            listOf(
                                Condition(value = text("{Source name}"), blank = false),
                                Condition(value = text("{Source name}"), isAny = listOf(text("{Target name}"))),
                                Condition(
                                    value = text("{Source currency}"),
                                    isAny = listOf(text("{Target currency}")),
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
                                                standing = LineIs.OWN,
                                                account = named("Wise"),
                                                asset = AssetPart(currency = text("{Target currency}")),
                                                amount = text("{Target amount (after fees)}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Interest from Wise",
                        conditions =
                            listOf(
                                Condition(value = text("{Direction}"), isAny = listOf(text("IN"))),
                                Condition(value = text("{Source name}"), isAny = listOf(text("Wise"))),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(account = named("Wise Interest")))),
                    ),
                    Rule(
                        name = "Money in",
                        conditions = listOf(Condition(value = text("{Direction}"), isAny = listOf(text("IN")))),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                asset = AssetPart(currency = text("{Target currency}")),
                                                amount = text("{Target amount (after fees)}"),
                                            ),
                                        "other" to LinePart(account = named("{Source name}")),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Charged by Wise",
                        conditions = listOf(Condition(value = text("{Target name}"), matches = "^TransferWise$")),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "other" to
                                            LinePart(
                                                standing = LineIs.FEE,
                                                feeOf = "own",
                                                amount = sum(text("{Source amount (after fees)}"), text("{Source fee amount}")),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Fee on money out",
                        conditions =
                            listOf(
                                Condition(value = text("{Direction}"), isAny = listOf(text("OUT"))),
                                Condition(value = text("{Target name}"), matches = "^TransferWise$", not = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "sourceFee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("{Source fee amount}")),
                                    ),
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
                                                account = named("Wise"),
                                                asset = AssetPart(currency = text("{Source currency}")),
                                                amount = sum(text("-{Source amount (after fees)}"), text("-{Source fee amount}")),
                                            ),
                                        "other" to LinePart(standing = LineIs.CLAIMED, account = named("{Target name}")),
                                    ),
                            ),
                    ),
                ),
        )

/**
 * Wise's balance statement (`statement_<balance>_<currency>_<from>_<to>.csv`): a file for each currency, whose signed `Amount`
 * is what the balance moved by, any fee included, and `Running Balance` what it held after. It books to the same "Wise" account
 * as the history, under the same ids, in UK time. A balance that holds investments adds the columns ending `-0`. A conversion
 * is a row in each currency's statement: the debit books the trade, naming what it bought, and the credit is left out. The
 * statement lists the interest itself, so it leaves nothing for a person to fill in. A payee's IBAN or account number says who
 * was paid, whatever the payee is called.
 */
internal val WISE_STATEMENT_CSV: Strategy
    get() =
        Strategy(
            name = "Wise Statement CSV",
            institution = "Wise",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "TransferWise ID",
                            "Date",
                            "Date Time",
                            "Amount",
                            "Currency",
                            "Description",
                            "Payment Reference",
                            "Running Balance",
                            "Exchange From",
                            "Exchange To",
                            "Exchange Rate",
                            "Payer Name",
                            "Payee Name",
                            "Payee Account Number",
                            "Merchant",
                            "Card Last Four Digits",
                            "Card Holder Full Name",
                            "Attachment",
                            "Note",
                            "Total fees",
                            "Exchange To Amount",
                            "Transaction Type",
                            "Transaction Details Type",
                        ),
                    optional =
                        listOf(
                            "Asset Base Currency Unit Price Amount-0",
                            "Asset Base Currency Unit Price Currency-0",
                            "Effective trade rate-0",
                            "Settlement Currency Unit Price Amount-0",
                            "Settlement Currency Unit Price Currency-0",
                            "Trade Side-0",
                            "Traded Asset Id Type-0",
                            "Traded Asset Id Value-0",
                            "Traded Units-0",
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        name = "The credit of a conversion",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Details Type}"),
                                    isAny = listOf(text("CONVERSION")),
                                ),
                                Condition(value = text("{Amount}"), sign = Sign.POSITIVE),
                            ),
                        then = Then(skip = text("The debit in the other currency's statement books the conversion")),
                    ),
                    Rule(
                        name = "Nothing moved",
                        conditions =
                            listOf(
                                Condition(value = text("{Amount}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{Amount}"), sign = Sign.NEGATIVE, not = true),
                            ),
                        then = Then(skip = text("Moves nothing")),
                    ),
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Date Time}"),
                                        formats = listOf("dd-MM-yyyy HH:mm:ss.SSS", "dd-MM-yyyy HH:mm:ss", "dd-MM-yyyy H:mm:ss"),
                                        zone = text("Europe/London"),
                                    ),
                                description = firstOf(text("{Payment Reference}"), text("{Note}"), text("{Description}")),
                                identifiers =
                                    mapOf(
                                        "Wise ID" to
                                            Value.Cases(
                                                read = text("{TransferWise ID}"),
                                                cases = listOf(Case(matches = "^(?!ACCRUAL_CHECKOUT-).+$", gives = text("$0"))),
                                            ),
                                        "Wise invoice" to
                                            Value.Cases(
                                                read = text("{TransferWise ID}"),
                                                cases = listOf(Case(matches = "^ACCRUAL_CHECKOUT-.+$", gives = text("$0"))),
                                            ),
                                    ),
                                attributes =
                                    mapOf(
                                        "Transaction type" to text("{Transaction Details Type}"),
                                        "Exchange rate" to text("{Exchange Rate}"),
                                        "Notes" to text("{Note}"),
                                        "Card last four digits" to text("{Card Last Four Digits}"),
                                    ),
                                lines =
                                    mapOf(
                                        "balance" to
                                            LinePart(
                                                standing = LineIs.BALANCE,
                                                account = named("Wise"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{Running Balance}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Conversion between two balances",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Details Type}"),
                                    isAny = listOf(text("CONVERSION")),
                                ),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to LinePart(exchanged = true),
                                        "other" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Wise"),
                                                asset = AssetPart(currency = text("{Exchange To}")),
                                                amount = text("{Exchange To Amount}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Charged by Wise",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Details Type}"),
                                    isAny = listOf(text("ACCRUAL_CHARGE")),
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.FEE, feeOf = "own"))),
                    ),
                    Rule(
                        name = "Interest from Wise",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction Details Type}"),
                                    isAny = listOf(text("ASSETS_DISTRIBUTION")),
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(account = named("Wise Interest")))),
                    ),
                    Rule(
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Wise"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{Amount}"),
                                            ),
                                        "other" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account =
                                                    described(
                                                        AccountPart(
                                                            name =
                                                                firstOf(
                                                                    text("{Merchant}"),
                                                                    text("{Payee Name}"),
                                                                    text("{Payer Name}"),
                                                                    text("{Description}"),
                                                                ),
                                                            iban = text("{Payee Account Number}"),
                                                        ),
                                                    ),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )

/**
 * Wise's API: profiles, each profile's balances, and each balance's statement, asked for in windows of at most 469 days. The
 * statement's amounts are decimal and signed, and `type` says which way the money went. Wise answers a statement request with
 * a challenge to sign, and gives statements only to profiles based in a few countries, which the profile's address says.
 * The profile's holder owns the Wise account.
 */
internal val WISE_API: Strategy
    get() =
        Strategy(
            name = "Wise",
            institution = "Wise",
            api =
                Api(
                    url = "https://api.wise.com",
                    connect =
                        Connect(
                            page = "https://wise.com/your-account/integrations-and-tools/api-tokens",
                            steps =
                                listOf(
                                    "Open the Wise API tokens page in your browser and sign in.",
                                    "Create a new API token (read access is sufficient) and copy it.",
                                    "Paste the token below and save.",
                                    "Statements are protected by Strong Customer Authentication: " +
                                        "generate a signing key below and register its public key in " +
                                        "Wise (Settings → API tokens → Manage public keys).",
                                    "Retrieving statements through the API is only supported for " +
                                        "profiles based in the US, Canada, Australia, New Zealand, " +
                                        "Singapore and Malaysia.",
                                ),
                        ),
                    auth = Auth(token = TokenAuth(challenge = Challenge())),
                ),
            requests =
                listOf(
                    Request(
                        name = "profiles",
                        path = "/v1/profiles",
                        items = "[*]",
                        rules =
                            listOf(
                                Rule(
                                    conditions = listOf(Condition(value = text("{details.firstName}"), blank = false)),
                                    then =
                                        Then(
                                            person =
                                                PersonPart(
                                                    name = text("{details.firstName} {details.lastName}"),
                                                    ids = mapOf("Wise profile id" to text("{id}")),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "addresses",
                        forEach = "profiles",
                        path = "/v1/addresses/{@profiles.details.primaryAddress}",
                    ),
                    Request(
                        name = "balances",
                        forEach = "profiles",
                        path = "/v4/profiles/{@profiles.id}/balances",
                        query = mapOf("types" to text("STANDARD")),
                        items = "[*]",
                    ),
                    Request(
                        name = "statements",
                        forEach = "balances",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{@addresses[*].details.country}"),
                                    matches = "(?i)^(US|CA|AU|NZ|SG|MY)$",
                                ),
                            ),
                        path =
                            "/v1/profiles/{@profiles.id}/balance-statements/{@balances.id}/st" +
                                "atement.json",
                        query = mapOf("currency" to text("{@balances.currency}"), "type" to text("FLAT")),
                        items = "transactions",
                        window = Window(from = "intervalStart", to = "intervalEnd", days = 469, goBack = 2190),
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            set =
                                                mapOf(
                                                    "size" to
                                                        Value.Cases(
                                                            read = text("{amount.value}"),
                                                            cases = listOf(Case(matches = "^-?(.+)$", gives = text("$1"))),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Money out",
                                    conditions = listOf(Condition(value = text("{type}"), isAny = listOf(text("CREDIT")), not = true)),
                                    then = Then(lines = mapOf("own" to LinePart(amount = text("-{size}")))),
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{date}"), formats = listOf("iso")),
                                            description = text("{details.description}"),
                                            identifiers = mapOf("Wise ID" to text("{referenceNumber}")),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name = text("Wise"),
                                                                        owner =
                                                                            PersonPart(
                                                                                name =
                                                                                    text(
                                                                                        "{@profiles.details.firstName} " +
                                                                                            "{@profiles.details.lastName}",
                                                                                    ),
                                                                                ids = mapOf("Wise profile id" to text("{@profiles.id}")),
                                                                            ),
                                                                    ),
                                                                ),
                                                            asset = AssetPart(currency = text("{amount.currency}")),
                                                            amount = text("{size}"),
                                                        ),
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name =
                                                                            firstOf(
                                                                                text("{details.merchant.name}"),
                                                                                text("{details.senderName}"),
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
