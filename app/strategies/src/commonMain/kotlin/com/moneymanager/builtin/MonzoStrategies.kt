package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.BankPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.TokenAuth
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.text

internal val MONZO_CSV: Strategy
    get() =
        Strategy(
            name = "Monzo CSV",
            institution = "Monzo",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Transaction ID",
                            "Date",
                            "Time",
                            "Type",
                            "Name",
                            "Amount",
                            "Currency",
                            "Local currency",
                            "Description",
                        ),
                    optional =
                        listOf(
                            "Emoji",
                            "Category",
                            "Local amount",
                            "Notes and #tags",
                            "Address",
                            "Receipt",
                            "Category split",
                            "Money Out",
                            "Money In",
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Date} {Time}"),
                                        formats = listOf("dd/MM/yyyy HH:mm:ss"),
                                        zone = text("UTC"),
                                    ),
                                description = firstOf(text("{Description}"), text("{Type}")),
                                identifiers = mapOf("Monzo Transaction ID" to text("{Transaction ID}")),
                                attributes =
                                    mapOf(
                                        "Bank's category" to text("{Category}"),
                                        "Notes and tags" to text("{Notes and #tags}"),
                                        "Merchant address" to text("{Address}"),
                                        "Receipt" to text("{Receipt}"),
                                        "Transaction type" to text("{Type}"),
                                    ),
                            ),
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
                        name = "Foreign merchant",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Currency}"),
                                    isAny = listOf(text("{Local currency}")),
                                    not = true,
                                ),
                                Condition(value = text("{Local amount}"), blank = false),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to LinePart(exchanged = true),
                                        "other" to
                                            LinePart(
                                                asset = AssetPart(currency = text("{Local currency}")),
                                                amount = text("-{Local amount}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Another Monzo customer",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("Monzo-to-Monzo")))),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "other" to
                                            LinePart(
                                                account =
                                                    described(
                                                        AccountPart(name = text("Monzo {Name}"), owner = PersonPart(name = text("{Name}"))),
                                                    ),
                                            ),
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
                                                account = LineAccountPart.Chosen,
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{Amount}"),
                                            ),
                                        "other" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = described(AccountPart(name = firstOf(text("{Name}"), text("{Type}")))),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )

internal val MONZO_API: Strategy
    get() =
        Strategy(
            name = "Monzo",
            institution = "Monzo",
            api =
                Api(
                    url = "https://api.monzo.com",
                    connect =
                        Connect(
                            page = "https://developers.monzo.com/",
                            steps =
                                listOf(
                                    "Log in to the developer playground and approve the login in Monzo.",
                                    "Copy the access token, paste it here, and approve API access in " +
                                        "the Monzo app.",
                                ),
                        ),
                    auth = Auth(token = TokenAuth()),
                ),
            requests =
                listOf(
                    Request(name = "accounts", path = "/accounts", items = "accounts"),
                    Request(
                        name = "transactions",
                        forEach = "accounts",
                        path = "/transactions",
                        query = mapOf("account_id" to text("{@accounts.id}")),
                        items = "transactions",
                        paging =
                            Paging(
                                kind = PagingKind.OLDEST,
                                send = "before",
                                read = "created",
                                formats = listOf("iso"),
                                size = 100,
                                sizeParameter = "limit",
                            ),
                        rules =
                            listOf(
                                Rule(
                                    name = "Receiving side of own currency conversion",
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{scheme}"),
                                                isAny = listOf(text("multi_currency_account_conversion")),
                                            ),
                                            Condition(value = text("{amount}"), sign = Sign.POSITIVE),
                                        ),
                                    then = Then(skip = text("The sending account reports the conversion")),
                                ),
                                Rule(
                                    name = "Nothing moved",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{amount}"), sign = Sign.POSITIVE, not = true),
                                            Condition(value = text("{amount}"), sign = Sign.NEGATIVE, not = true),
                                        ),
                                    then = Then(skip = text("Moves nothing")),
                                ),
                                Rule(
                                    name = "Rewards account",
                                    conditions = listOf(Condition(value = text("{@accounts.type}"), isAny = listOf(text("uk_rewards")))),
                                    then = Then(set = mapOf("ownName" to text("Monzo Rewards"))),
                                ),
                                Rule(
                                    name = "Joint account",
                                    conditions = listOf(Condition(value = text("{@accounts.owners[1].user_id}"), blank = false)),
                                    then =
                                        Then(
                                            set = mapOf("ownName" to text("Monzo Joint")),
                                            account =
                                                AccountPart(
                                                    ids = mapOf("Monzo account id" to text("{@accounts.id}")),
                                                    owner =
                                                        PersonPart(
                                                            name = text("{@accounts.owners[1].preferred_name}"),
                                                            ids = mapOf("Monzo user id" to text("{@accounts.owners[1].user_id}")),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Currency account",
                                    conditions = listOf(Condition(value = text("{@accounts.type}"), matches = "^uk_multi_currency")),
                                    then = Then(set = mapOf("ownName" to text("Monzo {@accounts.currency}"))),
                                ),
                                Rule(then = Then(set = mapOf("ownName" to text("Monzo")))),
                                Rule(
                                    name = "Declined",
                                    conditions = listOf(Condition(value = text("{decline_reason}"), blank = false)),
                                    then = Then(void = text("{decline_reason}")),
                                ),
                                Rule(
                                    name = "Foreign amount",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{local_currency}"), blank = false),
                                            Condition(
                                                value = text("{local_currency}"),
                                                isAny = listOf(text("{currency}")),
                                                not = true,
                                            ),
                                            Condition(value = text("{local_amount}"), blank = false),
                                        ),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "own" to LinePart(exchanged = true),
                                                    "other" to
                                                        LinePart(
                                                            asset = AssetPart(currency = text("{local_currency}")),
                                                            amount =
                                                                Value
                                                                    .Minor(minor = text("-{local_amount}"), of = text("{local_currency}")),
                                                            exchanged = true,
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "ATM by fee details",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{amount}"), sign = Sign.NEGATIVE),
                                            Condition(value = text("{atm_fees_detailed.fee_amount}"), blank = false),
                                        ),
                                    then = Then(set = mapOf("cash" to text("ATM"))),
                                ),
                                Rule(
                                    name = "ATM by label",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{amount}"), sign = Sign.NEGATIVE),
                                            Condition(value = text("{labels[*]}"), matches = """^withdrawal\.atm"""),
                                        ),
                                    then = Then(set = mapOf("cash" to text("ATM"))),
                                ),
                                Rule(
                                    name = "ATM by merchant category code",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{amount}"), sign = Sign.NEGATIVE),
                                            Condition(value = text("{metadata.mcc}"), isAny = listOf(text("6011"))),
                                        ),
                                    then = Then(set = mapOf("cash" to text("ATM"))),
                                ),
                                Rule(
                                    name = "Unnamed cash withdrawal",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{amount}"), sign = Sign.NEGATIVE),
                                            Condition(value = text("{category}"), isAny = listOf(text("cash"))),
                                            Condition(value = text("{merchant}"), blank = true),
                                            Condition(value = text("{merchant.name}"), blank = true),
                                            Condition(value = text("{counterparty.name}"), blank = true),
                                        ),
                                    then = Then(set = mapOf("cash" to text("ATM"))),
                                ),
                                Rule(
                                    name = "ATM",
                                    conditions = listOf(Condition(value = text("{cash}"), blank = false)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "other" to
                                                        LinePart(
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name = text("ATM"),
                                                                        ids = mapOf("Built-in account" to text("ATM")),
                                                                    ),
                                                                ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "ATM charge",
                                    conditions = listOf(Condition(value = text("{atm_fees_detailed.fee_amount}"), sign = Sign.POSITIVE)),
                                    then =
                                        Then(
                                            lines =
                                                mapOf(
                                                    "fee" to
                                                        LinePart(
                                                            standing = LineIs.FEE,
                                                            feeOf = "own",
                                                            amount =
                                                                Value
                                                                    .Minor(
                                                                        minor = text("{atm_fees_detailed.fee_amount}"),
                                                                        of = text("{currency}"),
                                                                    ),
                                                        ),
                                                ),
                                        ),
                                ),
                                Rule(
                                    name = "Counterparty IBAN",
                                    conditions =
                                        listOf(
                                            Condition(
                                                value = text("{counterparty.account_number}"),
                                                matches = "^[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}$",
                                            ),
                                        ),
                                    then = Then(set = mapOf("iban" to text("{counterparty.account_number}"))),
                                ),
                                Rule(
                                    name = "Counterparty UK bank details",
                                    conditions = listOf(Condition(value = text("{counterparty.account_number}"), matches = """^\d{8}$""")),
                                    then = Then(set = mapOf("bankNumber" to text("{counterparty.account_number}"))),
                                ),
                                Rule(
                                    name = "Stable counterparty identity",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{counterparty.user_id}"), matches = "^anonuser_", not = true),
                                        ),
                                    then = Then(set = mapOf("counterpartyId" to text("{counterparty.id}"))),
                                ),
                                Rule(
                                    name = "Personal counterparty",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{counterparty.beneficiary_account_type}"), matches = "(?i)^personal$"),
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
                                                                            firstOf(
                                                                                text("{counterparty.name}"),
                                                                                text("{counterparty.account_name}"),
                                                                            ),
                                                                        bank =
                                                                            BankPart(
                                                                                country = text("GB"),
                                                                                code = text("{counterparty.sort_code}"),
                                                                                number = text("{bankNumber}"),
                                                                            ),
                                                                        iban = text("{iban}"),
                                                                        ids =
                                                                            mapOf(
                                                                                "Monzo account id" to text("{counterparty.account_id}"),
                                                                                "Monzo counterparty id" to text("{counterpartyId}"),
                                                                            ),
                                                                        owner =
                                                                            PersonPart(
                                                                                name = text("{counterparty.name}"),
                                                                                ids =
                                                                                    mapOf(
                                                                                        "Monzo user id" to
                                                                                            Value.Cases(
                                                                                                read = text("{counterparty.user_id}"),
                                                                                                cases =
                                                                                                    listOf(
                                                                                                        Case(
                                                                                                            matches = "^user_.+",
                                                                                                            gives = text("$0"),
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
                                ),
                                Rule(
                                    then =
                                        Then(
                                            time = Value.Time(read = text("{created}"), formats = listOf("iso")),
                                            description =
                                                firstOf(
                                                    text("{description}"),
                                                    text("{merchant.name}"),
                                                    text("{counterparty.name}"),
                                                ),
                                            identifiers = mapOf("Monzo Transaction ID" to text("{id}")),
                                            attributes =
                                                mapOf(
                                                    "Bank's category" to text("{category}"),
                                                    "Scheme" to text("{scheme}"),
                                                    "Notes" to text("{notes}"),
                                                ),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name = text("{ownName}"),
                                                                        ids =
                                                                            mapOf(
                                                                                "Monzo account id" to
                                                                                    firstOf(text("{account_id}"), text("{@accounts.id}")),
                                                                            ),
                                                                        bank =
                                                                            BankPart(
                                                                                country = text("GB"),
                                                                                code = text("{@accounts.sort_code}"),
                                                                                number = text("{@accounts.account_number}"),
                                                                            ),
                                                                        owner =
                                                                            PersonPart(
                                                                                name = text("{@accounts.owners[0].preferred_name}"),
                                                                                ids =
                                                                                    mapOf(
                                                                                        "Monzo user id" to
                                                                                            text(
                                                                                                "{@accounts.own" +
                                                                                                    "ers[0].user_id}",
                                                                                            ),
                                                                                    ),
                                                                            ),
                                                                    ),
                                                                ),
                                                            asset = AssetPart(currency = text("{currency}")),
                                                            amount = Value.Minor(minor = text("{amount}"), of = text("{currency}")),
                                                        ),
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name =
                                                                            firstOf(
                                                                                text("{merchant.name}"),
                                                                                text("{counterparty.name}"),
                                                                                text("{counterparty.account_name}"),
                                                                                text("{description}"),
                                                                            ),
                                                                        bank =
                                                                            BankPart(
                                                                                country = text("GB"),
                                                                                code = text("{counterparty.sort_code}"),
                                                                                number = text("{bankNumber}"),
                                                                            ),
                                                                        iban = text("{iban}"),
                                                                        ids =
                                                                            mapOf(
                                                                                "Monzo account id" to text("{counterparty.account_id}"),
                                                                                "Monzo counterparty id" to text("{counterpartyId}"),
                                                                                "Monzo merchant id" to
                                                                                    firstOf(text("{merchant.id}"), text("{merchant}")),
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
