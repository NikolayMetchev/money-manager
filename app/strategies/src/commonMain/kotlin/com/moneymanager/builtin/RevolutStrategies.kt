package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.GapKindPart
import com.moneymanager.domain.model.rules.GapPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.sum
import com.moneymanager.domain.model.rules.text

/**
 * Revolut's account statement (`account-statement_<from>_<to>_en-gb_<id>.csv`): a file for each currency, whose signed
 * `Amount` leaves out the `Fee` beside it, and whose `Balance` is what the currency held once the row completed. Every file
 * books to the one account "Revolut", which holds a balance in each currency, at the time the row started, in UTC.
 *
 * The two sides of an exchange are rows in two files, "Exchanged to USD" out of the euros and the same words into the dollars,
 * stamped with the same second. Each is half of an exchange, so matching joins them into one trade inside the Revolut account,
 * whichever file comes first; until the other file is added, what was received is on Unidentified. An exchange naming no
 * currency ("Transfer to Revolut Ltd") is half of one too. One that didn't complete is left out, as half of it never pairs.
 *
 * A top-up never says where the money came from, so its payer is left unnamed, for the paying bank's record to fill in. A
 * transfer names a person after "To", "Transfer from", "SWIFT Transfer to" or "Payment from": when that is the account's own
 * holder, the money went to another of their accounts. Cash machines are "ATM", and a transfer to Revolut's exchange is
 * "Revolut X". The export has no id, but the running balance makes each row unique, so the product, start time, type,
 * description, amount and balance are its id. A pending row has no balance yet and is left for a later export, as is a row that moves
 * nothing (closing a currency); a reverted, declined or failed one didn't happen.
 */
val REVOLUT_CSV: Strategy
    get() =
        Strategy(
            name = "Revolut CSV",
            institution = "Revolut",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Type",
                            "Product",
                            "Started Date",
                            "Completed Date",
                            "Description",
                            "Amount",
                            "Fee",
                            "Currency",
                            "State",
                            "Balance",
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        name = "Pending",
                        conditions = listOf(Condition(value = text("{State}"), isAny = listOf(text("PENDING")))),
                        then = Then(skip = text("Has no balance yet: a later export holds it settled")),
                    ),
                    Rule(
                        name = "Moves nothing",
                        conditions =
                            listOf(
                                Condition(value = text("{Amount}"), matches = """^-?0+(?:\.0+)?$"""),
                                Condition(value = text("{Fee}"), matches = """^-?0+(?:\.0+)?$"""),
                            ),
                        then = Then(skip = text("Nothing moved: a closing row says only that the currency is empty")),
                    ),
                    Rule(
                        name = "An exchange that didn't complete",
                        conditions =
                            listOf(
                                Condition(value = text("{Type}"), isAny = listOf(text("Exchange"))),
                                Condition(value = text("{State}"), isAny = listOf(text("COMPLETED")), not = true),
                            ),
                        then = Then(skip = text("No exchange happened, and half of one would never pair")),
                    ),
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Started Date}"),
                                        formats = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"),
                                        zone = text("UTC"),
                                    ),
                                description = firstOf(text("{Description}"), text("{Type}")),
                                identifiers =
                                    mapOf(
                                        "Revolut row" to
                                            text(
                                                "{Product} {Started Date} {Type} {Description} {Currency} " +
                                                    "{Amount} {Balance}",
                                            ),
                                    ),
                                attributes = mapOf("Revolut type" to text("{Type}"), "Product" to text("{Product}")),
                                lines =
                                    mapOf(
                                        "balance" to
                                            LinePart(
                                                standing = LineIs.BALANCE,
                                                account = named("Revolut"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{Balance}"),
                                                at =
                                                    Value.Time(
                                                        read = text("{Completed Date}"),
                                                        formats = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"),
                                                        zone = text("UTC"),
                                                    ),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Didn't happen",
                        conditions =
                            listOf(
                                Condition(value = text("{State}"), isAny = listOf(text("COMPLETED")), not = true),
                            ),
                        then = Then(void = text("Revolut state {State}")),
                    ),
                    Rule(
                        name = "Half of an exchange",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("Exchange")))),
                        then =
                            Then(
                                lines = mapOf("own" to LinePart(exchanged = true)),
                                gaps = listOf(GapPart(name = "The other half of the exchange", kind = GapKindPart.PART)),
                            ),
                    ),
                    Rule(
                        name = "Charged by Revolut",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("Fee")))),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("-{Amount}"))),
                            ),
                    ),
                    Rule(
                        name = "Fee beside the amount",
                        conditions = listOf(Condition(value = text("{Fee}"), sign = Sign.POSITIVE)),
                        then =
                            Then(
                                lines = mapOf("fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = text("{Fee}"))),
                            ),
                    ),
                    Rule(
                        name = "Cash machine",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("ATM")))),
                        then = Then(lines = mapOf("other" to LinePart(account = named("ATM")))),
                    ),
                    Rule(
                        name = "To Revolut's exchange",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("REVX_TRANSFER")))),
                        then = Then(lines = mapOf("other" to LinePart(account = named("Revolut X")))),
                    ),
                    Rule(
                        name = "A top-up says nothing of the payer",
                        conditions = listOf(Condition(value = text("{Description}"), matches = """(?i)\btop-up\b""")),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED))),
                    ),
                    Rule(
                        name = "A transfer to or from a company",
                        conditions =
                            listOf(
                                Condition(value = text("{Type}"), isAny = listOf(text("Exchange")), not = true),
                                Condition(
                                    value = text("{Description}"),
                                    matches =
                                        "^(?:(?:International |SWIFT )?Transfer (?:to|from) |To |From |" +
                                            """Payment from )\S""",
                                ),
                                Condition(value = text("{Description}"), matches = COMPANY_NAME),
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
                                                                    read = text("{Description}"),
                                                                    cases =
                                                                        listOf(
                                                                            Case(
                                                                                matches =
                                                                                    "^(?:(?:International |SWIFT " +
                                                                                        ")?Transfer (?:to|from) |To |From |" +
                                                                                        """Payment from )\s*(.+?)\s*$""",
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
                    Rule(
                        name = "A transfer to or from a person",
                        conditions =
                            listOf(
                                Condition(value = text("{Type}"), isAny = listOf(text("Exchange")), not = true),
                                Condition(
                                    value = text("{Description}"),
                                    matches =
                                        "^(?:(?:International |SWIFT )?Transfer (?:to|from) |To |From |" +
                                            """Payment from )\S""",
                                ),
                                Condition(value = text("{Description}"), matches = COMPANY_NAME, not = true),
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
                                                                    read = text("{Description}"),
                                                                    cases =
                                                                        listOf(
                                                                            Case(
                                                                                matches =
                                                                                    "^(?:(?:International |SWIFT " +
                                                                                        ")?Transfer (?:to|from) |To |From |" +
                                                                                        """Payment from )\s*(.+?)\s*$""",
                                                                                gives = text("$1"),
                                                                            ),
                                                                        ),
                                                                ),
                                                            owner =
                                                                PersonPart(
                                                                    name =
                                                                        Value.Cases(
                                                                            read = text("{Description}"),
                                                                            cases =
                                                                                listOf(
                                                                                    Case(
                                                                                        matches =
                                                                                            "^(?:(?:International |SWIFT " +
                                                                                                ")?Transfer (?:to|from) |To |From |" +
                                                                                                """Payment from )\s*(.+?)\s*$""",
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
                    Rule(
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Revolut"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = sum(text("{Amount}"), text("-{Fee}")),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Anyone else",
                        conditions =
                            listOf(
                                Condition(value = text("{Type}"), isAny = listOf(text("Exchange")), not = true),
                                Condition(value = text("{Description}"), matches = """(?i)\btop-up\b""", not = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "other" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = described(AccountPart(name = firstOf(text("{Description}"), text("{Type}")))),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )
