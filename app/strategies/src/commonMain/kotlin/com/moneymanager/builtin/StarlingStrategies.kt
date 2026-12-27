package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.BankPart
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.TokenAuth
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.text

/**
 * Starling's API. One token lists the accounts; each account's identifiers say its sort code and number, and its feed is
 * asked for by the account and its default category. Amounts are minor units, and `direction` says which way the money
 * went. The account holder is one person, who owns every account. The feed was once asked for at other paths, which
 * responses kept from then still name.
 */
internal val STARLING_API: Strategy
    get() =
        Strategy(
            name = "Starling",
            institution = "Starling",
            api =
                Api(
                    url = "https://api.starlingbank.com",
                    connect =
                        Connect(
                            page = "https://developer.starlingbank.com/",
                            steps =
                                listOf(
                                    "Open the Starling Developer portal in your browser and sign in " +
                                        "with your Starling account.",
                                    "Create a personal access token with the account:read, " +
                                        "transaction:read and account-holder-name:read scopes.",
                                    "Copy the token, paste it here and save.",
                                ),
                        ),
                    auth = Auth(token = TokenAuth()),
                ),
            requests =
                listOf(
                    Request(name = "accounts", path = "/api/v2/accounts", items = "accounts"),
                    Request(
                        name = "holder",
                        path = "/api/v2/account-holder/individual",
                        rules = listOf(Rule(then = Then(person = PersonPart(name = text("{firstName} {lastName}"))))),
                    ),
                    Request(
                        name = "identifiers",
                        forEach = "accounts",
                        path = "/api/v2/accounts/{@accounts.accountUid}/identifiers",
                        rules =
                            listOf(
                                Rule(
                                    then =
                                        Then(
                                            account =
                                                AccountPart(
                                                    ids = mapOf("Starling account id" to text("{@accounts.accountUid}")),
                                                    bank =
                                                        BankPart(
                                                            country = text("GB"),
                                                            code = text("{bankIdentifier}"),
                                                            number = text("{accountIdentifier}"),
                                                        ),
                                                    iban = text("{iban}"),
                                                ),
                                        ),
                                ),
                            ),
                    ),
                    Request(
                        name = "feed",
                        forEach = "accounts",
                        path =
                            "/api/v2/feed/account/{@accounts.accountUid}/category/{@accounts." +
                                "defaultCategory}/paginated-transactions",
                        earlierPaths =
                            listOf(
                                "/api/v2/feed/account/{@accounts.accountUid}/category/{@accounts." +
                                    "defaultCategory}",
                                "/api/v2/feed/account/{@accounts.accountUid}/category/{@accounts." +
                                    "defaultCategory}/transactions-between",
                            ),
                        items = "feedItems",
                        window = Window(from = "minTransactionTimestamp", to = "maxTransactionTimestamp", goBack = 7300),
                        paging =
                            Paging(
                                kind = PagingKind.TOKEN,
                                send = "cursor",
                                read = "links.next",
                                link = true,
                                linkQuery = listOf("cursor", "pageToFetch"),
                            ),
                        rules =
                            listOf(
                                Rule(
                                    name = "Declined",
                                    conditions = listOf(Condition(value = text("{status}"), isAny = listOf(text("DECLINED")))),
                                    then = Then(void = text("Declined")),
                                ),
                                Rule(
                                    name = "Money out",
                                    conditions = listOf(Condition(value = text("{direction}"), isAny = listOf(text("OUT")))),
                                    then = Then(set = mapOf("signed" to text("-{amount.minorUnits}"))),
                                ),
                                Rule(then = Then(set = mapOf("signed" to text("{amount.minorUnits}")))),
                                Rule(
                                    name = "A person",
                                    conditions =
                                        listOf(
                                            Condition(value = text("{counterPartyType}"), matches = "^(Personal|PAYEE|SENDER)$"),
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
                                                                        name = firstOf(text("{counterPartyName}"), text("{reference}")),
                                                                        bank =
                                                                            BankPart(
                                                                                country = text("GB"),
                                                                                code = text("{counterPartySubEntityIdentifier}"),
                                                                                number = text("{counterPartySubEntitySubIdentifier}"),
                                                                            ),
                                                                        ids =
                                                                            mapOf(
                                                                                "Starling " +
                                                                                    "counterparty id" to text("{counterPartyUid}"),
                                                                            ),
                                                                        owner =
                                                                            PersonPart(
                                                                                name = text("{counterPartyName}"),
                                                                                ids =
                                                                                    mapOf(
                                                                                        "Starling " +
                                                                                            "counterparty id" to text("{counterPartyUid}"),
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
                                            time = Value.Time(read = text("{transactionTime}"), formats = listOf("iso")),
                                            description = firstOf(text("{reference}"), text("{counterPartyName}")),
                                            identifiers = mapOf("Starling feed item" to text("{feedItemUid}")),
                                            lines =
                                                mapOf(
                                                    "own" to
                                                        LinePart(
                                                            standing = LineIs.OWN,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name = text("Starling"),
                                                                        ids =
                                                                            mapOf(
                                                                                "Starling account id" to text("{@accounts.accountUid}"),
                                                                            ),
                                                                        owner =
                                                                            PersonPart(
                                                                                name = text("{@holder[*].firstName} {@holder[*].lastName}"),
                                                                            ),
                                                                    ),
                                                                ),
                                                            asset = AssetPart(currency = text("{amount.currency}")),
                                                            amount = Value.Minor(minor = text("{signed}"), of = text("{amount.currency}")),
                                                        ),
                                                    "other" to
                                                        LinePart(
                                                            standing = LineIs.CLAIMED,
                                                            account =
                                                                described(
                                                                    AccountPart(
                                                                        name = firstOf(text("{counterPartyName}"), text("{reference}")),
                                                                        bank =
                                                                            BankPart(
                                                                                country = text("GB"),
                                                                                code = text("{counterPartySubEntityIdentifier}"),
                                                                                number = text("{counterPartySubEntitySubIdentifier}"),
                                                                            ),
                                                                        ids =
                                                                            mapOf(
                                                                                "Starling " +
                                                                                    "counterparty id" to text("{counterPartyUid}"),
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
