package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

/**
 * American Express's QIF statements end every record's memo with "Process Date dd/mm/yyyy", after a merchant type such as
 * "RETAIL GOODS", which is how they are told from another bank's. The payee is the merchant, and the check number is Amex's own
 * reference. It is kept, not used to tell purchases apart: a PDF statement of the same purchases has none, and the QIF and
 * the PDF of one month have to pair. A payment into the card ("PAYMENT RECEIVED - THANK YOU")
 * doesn't say who paid, so its claim names no account: the engine finds the bank's record of it.
 */
internal val AMERICAN_EXPRESS_QIF: Strategy
    get() =
        Strategy(
            name = "American Express QIF",
            institution = "American Express",
            recognise =
                Recognise(
                    kind = FileKind.QIF,
                    columns =
                        listOf(
                            "Date",
                            "Amount",
                            "Payee",
                            "Memo",
                            "Category",
                            "Transfer Account",
                            "Check Number",
                            "Cleared",
                            "Account",
                        ),
                    conditions =
                        listOf(
                            Condition(value = text("{Memo}"), matches = """\bProcess Date \d{2}/\d{2}/\d{4}\s*$"""),
                        ),
                ),
            rules =
                listOf(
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
                        name = "Everything",
                        then =
                            Then(
                                time = Value.Time(read = text("{Date}"), formats = listOf("dd/MM/yyyy"), zone = text("UTC")),
                                description = text("{Payee}"),
                                attributes =
                                    mapOf(
                                        "Reference" to text("{Check Number}"),
                                        "Process date" to
                                            Value.Cases(
                                                read = text("{Memo}"),
                                                cases =
                                                    listOf(
                                                        Case(matches = """\bProcess Date (\d{2}/\d{2}/\d{4})\s*$""", gives = text("$1")),
                                                    ),
                                            ),
                                        "Merchant type" to
                                            Value.Cases(
                                                read = text("{Memo}"),
                                                cases = listOf(Case(matches = """^\s*(\S.*?)\s+Process Date\b""", gives = text("$1"))),
                                            ),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("American Express"),
                                                asset = AssetPart(currency = text("GBP")),
                                                amount = text("{Amount}"),
                                            ),
                                        "other" to LinePart(standing = LineIs.CLAIMED),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A merchant",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Payee}"),
                                    matches = """^(?:PAYMENT|DIRECT DEBIT) RECEIVED\b""",
                                    not = true,
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(account = named("{Payee}")))),
                    ),
                ),
        )

/**
 * American Express's monthly PDF statements, in every layout since 2008. The text rules read the statement date from the page
 * header (`xxxx-xxxxxx-01234   19/01/13`) and start a row at each transaction: one date in the 2008 layout
 * (`February 28  MERCHANT  29.29`), the transaction's and the process date since (`Jan 2  Jan 3  MERCHANT  ref  53.98  42.87`,
 * the last amount in sterling). The lines below add to it: `CR`, alone or after the currency's name, is a credit, and a foreign
 * spend has its exchange rate and fee. A section's `Total …` line ends the row above it, as a total can be a credit too.
 *
 * Rows carry no year, so it is the statement's, or the year before for a date after the statement's. Payments into the card,
 * and a credit balance paid back, don't say which bank: their claims name no account, and the engine finds the bank's record.
 */
internal val AMERICAN_EXPRESS_PDF: Strategy
    get() =
        Strategy(
            name = "American Express PDF",
            institution = "American Express",
            recognise = Recognise(kind = FileKind.PDF, columns = listOf("statementDate", "website")),
            text =
                listOf(
                    Rule(
                        name = "Website",
                        then = Then(capture = """\b(?<website>americanexpress\.co\.uk)\b""", row = TextRow.EVERY),
                    ),
                    Rule(
                        name = "Statement date",
                        then = Then(capture = """xxxx-xxxxxx-\d+\s+(?<statementDate>\d{2}/\d{2}/\d{2})\b""", row = TextRow.EVERY),
                    ),
                    Rule(
                        name = "Transaction",
                        then =
                            Then(
                                capture =
                                    "^(?<month>Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|" +
                                        """Dec)[a-z]* +(?<day>\d{1,2})(?: +(?:Jan|Feb|Mar|Apr|May|Jun|Jul|""" +
                                        """Aug|Sep|Oct|Nov|Dec)[a-z]* +\d{1,2} +| {2,})(?<description>.+?) """ +
                                        """{2,}(?:(?<foreignAmount>[\d,]+\.\d\d) +)?(?<amount>[\d,]+\.\d\d)$""",
                                row = TextRow.NEW,
                                set = mapOf("date" to text("{day} {month}")),
                            ),
                    ),
                    Rule(name = "Credit", then = Then(capture = """^(?:.*\s)?(?<credit>CR)$""", row = TextRow.SAME)),
                    Rule(
                        name = "Exchange rate",
                        then = Then(capture = """\bExchange Rate (?<exchangeRate>\d*\.\d+)""", row = TextRow.SAME),
                    ),
                    Rule(
                        name = "Foreign fee",
                        then = Then(capture = """\bNonsterling Transaction Fee (?<foreignFee>\d*\.\d+)""", row = TextRow.SAME),
                    ),
                    Rule(name = "Section total", then = Then(capture = """^Total\b""", row = TextRow.NEW)),
                ),
            rules =
                listOf(
                    Rule(
                        name = "A section's total",
                        conditions = listOf(Condition(value = text("{date}"), blank = true)),
                        then = Then(skip = text("A section's total, not a transaction")),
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
                        name = "A credit",
                        conditions = listOf(Condition(value = text("{credit}"), blank = false)),
                        then = Then(lines = mapOf("own" to LinePart(standing = LineIs.OWN, amount = text("{amount}")))),
                    ),
                    Rule(
                        name = "Everything",
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{date}"),
                                        formats = listOf("d MMM"),
                                        zone = text("UTC"),
                                        yearFrom = Value.Time(read = text("{statementDate}"), formats = listOf("dd/MM/yy")),
                                    ),
                                description = text("{description}"),
                                attributes =
                                    mapOf(
                                        "Foreign amount" to text("{foreignAmount}"),
                                        "Exchange rate" to text("{exchangeRate}"),
                                        "Foreign fee" to text("{foreignFee}"),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("American Express"),
                                                asset = AssetPart(currency = text("GBP")),
                                                amount = text("-{amount}"),
                                            ),
                                        "other" to LinePart(standing = LineIs.CLAIMED),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A merchant",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{description}"),
                                    matches = """^(?:(?:PAYMENT|DIRECT DEBIT) RECEIVED|CREDIT BALANCE REFUNDED)\b""",
                                    not = true,
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(account = named("{description}")))),
                    ),
                ),
        )
