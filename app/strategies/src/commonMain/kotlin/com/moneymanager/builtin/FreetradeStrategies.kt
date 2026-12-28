package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

/** The file's name naming the ISA as a word of its own, so that `visa.csv` isn't one. */
private const val FREETRADE_ISA = """(?i)(?:^|[^a-z])ISA(?:[^a-z]|$)"""

/** The file's name naming the general investment account. */
private const val FREETRADE_GIA = """(?i)(?:^|[^a-z])GIA(?:[^a-z]|$)"""

/** The account every row of the file belongs to, from the file's name. */
private val FREETRADE_ACCOUNT =
    Value.Cases(
        read = text("{@file}"),
        cases =
            listOf(
                Case(matches = FREETRADE_ISA, gives = text("Freetrade ISA")),
                Case(matches = FREETRADE_GIA, gives = text("Freetrade GIA")),
            ),
    )

/**
 * Freetrade's activity export (`freetrade_ISA_all_activity_…csv`). Each account type exports its own file with the same
 * columns, and nothing inside says which it is, so the file's name gives the account, "Freetrade ISA" or "Freetrade GIA". A
 * file whose name says neither isn't recognised rather than guessed. Times are UTC, to the millisecond.
 *
 * Every amount is positive, so `Type` and `Buy / Sell` give the sign. A row of a type this doesn't know says nothing of where
 * its money went, so it can't be read, rather than leaving a balance silently wrong. An order trades the account's cash for
 * shares, named by their ticker. Its total already includes its stamp duty and FX fee, which are only kept as attributes: as
 * fees they would be charged twice. A dividend, which names a ticker and a quantity too, stays cash. A free share is paid for
 * by "Freetrade Free Shares", as it costs the account's cash nothing. A top-up or a withdrawal never says which bank the money
 * came from or went to, so it is left for the bank's record to fill in. A dividend, and a REIT's property income distribution,
 * comes from "Freetrade Dividends", and interest from "Freetrade Interest". A monthly statement moves no money.
 */
internal val FREETRADE_CSV: Strategy
    get() =
        Strategy(
            name = "Freetrade CSV",
            institution = "Freetrade",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Title",
                            "Type",
                            "Timestamp",
                            "Account Currency",
                            "Total Amount in Account Currency",
                            "Buy / Sell",
                            "Ticker",
                            "ISIN",
                            "Price per Share in Account Currency",
                            "Stamp Duty",
                            "Quantity",
                            "Venue",
                            "Order ID",
                            "Order Type",
                            "Instrument Currency",
                            "Total Amount in Instrument Currency",
                            "Price per Share",
                            "FX Rate",
                            "Base FX Rate",
                            "FX Fee (BPS)",
                            "FX Fee Amount",
                            "Dividend Ex Date",
                            "Dividend Pay Date",
                            "Dividend Eligible Quantity",
                            "Dividend Amount Per Share",
                            "Dividend Gross Distribution Amount",
                            "Dividend Net Distribution Amount",
                            "Dividend Withheld Tax Percentage",
                            "Dividend Withheld Tax Amount",
                            "Stock Split Ex Date",
                            "Stock Split Pay Date",
                            "Stock Split New ISIN",
                            "Stock Split Rate of Share Outturn From",
                            "Stock Split Rate of Share Outturn To",
                            "Stock Split Maintain Holding of Initial ISIN",
                            "Stock Split New Share Quantity",
                            "Stock Split Rate of Cash Outturn Amount",
                            "Stock Split Rate of Cash Outturn Currency",
                            "Stock Split Cash Outturn Received Amount",
                            "Stock Split Has Fractional Payout",
                            "Stock Split Rate of Fractional Payout Amount",
                            "Stock Split Rate of Fractional Payout Currency",
                            "Stock Split Fractional Payout Cash Received Amount",
                            "Stock Split Fractional Payout Cash Received Currency",
                        ),
                    conditions =
                        listOf(
                            Condition(value = text("{@file}"), matches = "(?i)(?:^|[^a-z])(?:ISA|GIA)(?:[^a-z]|$)"),
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        name = "A statement moves no money",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("MONTHLY_STATEMENT")))),
                        then = Then(skip = text("A monthly statement moves no money")),
                    ),
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Timestamp}"),
                                        formats = listOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd"),
                                        zone = text("UTC"),
                                    ),
                                description = text("{Title}"),
                                identifiers = mapOf("Freetrade row" to text("{Timestamp} {Type} {Total Amount in Account Currency}")),
                                attributes =
                                    mapOf(
                                        "Freetrade type" to text("{Type}"),
                                        "Freetrade order" to text("{Order ID}"),
                                        "Ticker" to text("{Ticker}"),
                                        "ISIN" to text("{ISIN}"),
                                        "Venue" to text("{Venue}"),
                                        "Stamp duty" to text("{Stamp Duty}"),
                                        "FX fee" to text("{FX Fee Amount}"),
                                        "Withheld tax" to text("{Dividend Withheld Tax Amount}"),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A free share",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("FREESHARE_ORDER")))),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "cash" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Freetrade Free Shares"),
                                                asset = AssetPart(currency = text("{Account Currency}")),
                                                amount = text("-{Total Amount in Account Currency}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A sale",
                        conditions =
                            listOf(
                                Condition(value = text("{Type}"), isAny = listOf(text("ORDER"))),
                                Condition(value = text("{Buy / Sell}"), isAny = listOf(text("SELL"))),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "shares" to LinePart(amount = text("-{Quantity}")),
                                        "cash" to LinePart(amount = text("{Total Amount in Account Currency}")),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "An order trades cash for shares",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Type}"),
                                    isAny = listOf(text("ORDER"), text("FREESHARE_ORDER")),
                                ),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "cash" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = described(AccountPart(name = FREETRADE_ACCOUNT)),
                                                asset = AssetPart(currency = text("{Account Currency}")),
                                                amount = text("-{Total Amount in Account Currency}"),
                                                exchanged = true,
                                            ),
                                        "shares" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = described(AccountPart(name = FREETRADE_ACCOUNT)),
                                                asset = AssetPart(ticker = text("{Ticker}")),
                                                amount = text("{Quantity}"),
                                                exchanged = true,
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Money out",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("WITHDRAWAL")))),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to LinePart(amount = text("-{Total Amount in Account Currency}")),
                                        "other" to LinePart(standing = LineIs.CLAIMED),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A top-up says nothing of the bank",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("TOP_UP")))),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED))),
                    ),
                    Rule(
                        name = "Interest",
                        conditions = listOf(Condition(value = text("{Type}"), isAny = listOf(text("INTEREST_FROM_CASH")))),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Freetrade Interest"))),
                            ),
                    ),
                    Rule(
                        name = "A dividend",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Type}"),
                                    isAny = listOf(text("DIVIDEND"), text("PROPERTY")),
                                ),
                            ),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Freetrade Dividends"))),
                            ),
                    ),
                    Rule(
                        name = "Cash in or out",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Type}"),
                                    isAny = listOf(text("ORDER"), text("FREESHARE_ORDER")),
                                    not = true,
                                ),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = described(AccountPart(name = FREETRADE_ACCOUNT)),
                                                asset = AssetPart(currency = text("{Account Currency}")),
                                                amount = text("{Total Amount in Account Currency}"),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )
