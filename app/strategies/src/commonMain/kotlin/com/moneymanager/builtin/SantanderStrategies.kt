package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

/**
 * Santander's QIF statements put the whole of a transaction's text in the payee: "DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS
 * REF …, MANDATE NO 0013, 1352.23". The patterns were tuned against a full statement history; ".*?\bTO" skips the "VIA FASTER
 * PAYMENT" and "REF.<x>" that vary from row to row. A pended payment to someone is theirs, and any other pended text is a fee
 * of the account.
 *
 * The old app matched every pattern ignoring case, so each pattern here does too: `(?i)`.
 */
internal val SANTANDER_QIF: Strategy
    get() =
        Strategy(
            name = "Santander QIF",
            institution = "Santander",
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
                            Condition(
                                value = text("{Payee}"),
                                matches =
                                    """(?i)^(CARD PAYMENT|DIRECT DEBIT|\d+ DIRECT DEBIT|FASTER """ +
                                        """PAYMENTS RECEIPT|PAYM\b|BILL PAYMENT|STANDING ORDER|Third party """ +
                                        "payment|CASH |CHEQUE|BANK GIRO CREDIT|MONTHLY ACCOUNT FEE|" +
                                        "INTEREST|MAINTAINING THE ACCOUNT|CREDIT FROM|TRANSFER)",
                            ),
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        name = "Everything",
                        then =
                            Then(
                                set =
                                    mapOf(
                                        "person" to
                                            Value.Cases(
                                                read = text("{Payee}"),
                                                cases =
                                                    listOf(
                                                        Case(
                                                            matches = """(?i)^FASTER PAYMENTS RECEIPT\b.*?\bFROM\s+([^,]+?)\s*,""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^PAYM\b.*?\bFROM\s+([^,]+?)\s*(?:,|\s+REFERENCE\b)""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^PAYM\b.*?\bTO\s+(.+?)(?:\s+REFERENCE\b|,)""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches =
                                                                """(?i)^BILL PAYMENT\b.*?\bTO\s+(.+?)(?:\s+REFERENCE\b|""" +
"""\s+MANDATE\b|,)""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^BILL PAYMENT\b.*?\bFROM\s+([^,]+?)\s*(?:,|\s+REFERENCE\b)""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^PENDED\b.*?\bTO\s+(.+?)(?:\s+REFERENCE\b|,)""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches =
                                                                """(?i)^STANDING """ +
"""ORDER\b.*?\bTO\s+(.+?)(?:\s+REFERENCE\b|\s+MANDATE\b|,)""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^Third party payment\b.*?\bto\s+(.+?)(?:\s+Reference\b|,)""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^TRANSFER\b.*?\bTO\s+(.+?)(?:\s+REFERENCE\b|,)""",
                                                            gives = text("$1"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^TRANSFER\b.*?\bFROM\s+([^,.]+?)\s*(?:,|\.|\s+REFERENCE\b)""",
                                                            gives = text("$1"),
                                                        ),
                                                    ),
                                            ),
                                    ),
                                time = Value.Time(read = text("{Date}"), formats = listOf("dd/MM/yyyy"), zone = text("UTC")),
                                description =
                                    firstOf(
                                        Value.Cases(
                                            read = text("{Payee}"),
                                            cases =
                                                listOf(
                                                    Case(matches = """(?i)^(.*?),\s*[\d][\d.,]*\s*(?:GBP)?\s*$""", gives = text("$1")),
                                                ),
                                        ),
                                        text("{Payee}"),
                                        text("{Memo}"),
                                    ),
                                attributes =
                                    mapOf(
                                        "Transaction type" to
                                            Value.Cases(
                                                read = text("{Payee}"),
                                                cases =
                                                    listOf(
                                                        Case(matches = """(?i)^\d+ Direct Debit""", gives = text("Cashback")),
                                                        Case(matches = "(?i)^MY OFFERS", gives = text("Cashback")),
                                                        Case(matches = "(?i)^CARD PAYMENT TO", gives = text("Card payment")),
                                                        Case(matches = "(?i)^DIRECT DEBIT", gives = text("Direct debit")),
                                                        Case(matches = "(?i)^FASTER PAYMENTS RECEIPT", gives = text("Faster payment in")),
                                                        Case(matches = """(?i)^PAYM\b""", gives = text("Paym")),
                                                        Case(matches = "(?i)^BILL PAYMENT", gives = text("Bill payment")),
                                                        Case(matches = "(?i)^STANDING ORDER", gives = text("Standing order")),
                                                        Case(matches = "(?i)^Third party payment", gives = text("Third party payment")),
                                                        Case(matches = """(?i)^TRANSFER\b""", gives = text("Transfer")),
                                                        Case(matches = """(?i)^CASH\b""", gives = text("Cash")),
                                                        Case(matches = """(?i)^CHEQUE\b""", gives = text("Cheque")),
                                                        Case(matches = "(?i)^BANK GIRO CREDIT", gives = text("Bank giro credit")),
                                                        Case(matches = "(?i)^CREDIT FROM", gives = text("Credit")),
                                                        Case(matches = "(?i)^INTEREST", gives = text("Interest")),
                                                        Case(matches = """(?i)^LOAN\b""", gives = text("Loan")),
                                                        Case(
                                                            matches = "(?i)^(MONTHLY ACCOUNT FEE|MAINTAINING THE ACCOUNT)",
                                                            gives = text("Account fee"),
                                                        ),
                                                    ),
                                            ),
                                        "Reference" to
                                            Value.Cases(
                                                read = text("{Payee}"),
                                                cases =
                                                    listOf(
                                                        Case(
                                                            matches = """(?i)(?:REFERENCE|REF)\b\.?\s*(.+?)\s*(?:,|\s+MANDATE\b)""",
                                                            gives = text("$1"),
                                                        ),
                                                    ),
                                            ),
                                        "Mandate" to
                                            Value.Cases(
                                                read = text("{Payee}"),
                                                cases = listOf(Case(matches = """(?i)MANDATE NO\s*(\d+)""", gives = text("$1"))),
                                            ),
                                        "Posted date" to
                                            Value.Cases(
                                                read = text("{Payee}"),
                                                cases = listOf(Case(matches = """(?i)\bON\s+(\d{2}-\d{2}-\d{4})""", gives = text("$1"))),
                                            ),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = LineAccountPart.Chosen,
                                                asset = AssetPart(currency = text("GBP")),
                                                amount = text("{Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "The account's own fees",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Payee}"),
                                    matches =
                                        """(?i)^(?!PENDED\b.*?\bTO\s+(.+?)(?:\s+REFERENCE\b|,))(MONTHLY """ +
                                            "ACCOUNT FEE|MAINTAINING THE ACCOUNT|UNARRANGED|NON-STERLING|" +
                                            """PENDED|PENDING)\b""",
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.FEE, feeOf = "own"))),
                    ),
                    Rule(
                        name = "A payment to or from a company",
                        conditions = listOf(Condition(value = text("{person}"), matches = COMPANY_NAME)),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("{person}")))),
                    ),
                    Rule(
                        name = "A payment to or from a person",
                        conditions =
                            listOf(
                                Condition(value = text("{person}"), blank = false),
                                Condition(value = text("{person}"), matches = COMPANY_NAME, not = true),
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
                                                        AccountPart(name = text("{person}"), owner = PersonPart(name = text("{person}"))),
                                                    ),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Anyone else",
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
                                                                    Value.Cases(
                                                                        read = text("{Payee}"),
                                                                        cases =
                                                                            listOf(
                                                                                Case(
                                                                                    matches = """(?i)^\d+ Direct Debit Payments?\b""",
                                                                                    gives = text("Santander Cashback"),
                                                                                ),
                                                                                Case(
                                                                                    matches = """(?i)^MY OFFERS\b""",
                                                                                    gives = text("Santander Cashback"),
                                                                                ),
                                                                                Case(
                                                                                    matches = """(?i)^DIRECT DEBIT INDEMNITY\b""",
                                                                                    gives = text("Santander Direct Debit Indemnity"),
                                                                                ),
                                                                                Case(
                                                                                    matches = """(?i)^DIRECT DEBIT REVERSAL\b""",
                                                                                    gives = text("Santander Direct Debit Reversal"),
                                                                                ),
                                                                                Case(
                                                                                    matches =
                                                                                        """(?i)^DIRECT DEBIT PAYMENT """ +
"""TO\s+(.+?)(?:\s+REF\b|\s+MANDATE\b|,)""",
                                                                                    gives = text("$1"),
                                                                                ),
                                                                                Case(
                                                                                    matches =
                                                                                        """(?i)^CARD PAYMENT """ +
"""TO\s+(.+?)(?:,|\s+ON\b)""",
                                                                                    gives = text("$1"),
                                                                                ),
                                                                                Case(matches = """(?i)^CASH\b""", gives = text("Cash")),
                                                                                Case(
                                                                                    matches = """(?i)^WITHDRAWAL\b""",
                                                                                    gives = text("Cash"),
                                                                                ),
                                                                                Case(matches = """(?i)^CHEQUE\b""", gives = text("Cheque")),
                                                                                Case(
                                                                                    matches =
                                                                                        """(?i)^BANK GIRO CREDIT """ +
"""REF\s+\d*([^,]+?)\s*,""",
                                                                                    gives = text("$1"),
                                                                                ),
                                                                                Case(
                                                                                    matches = """(?i)^CREDIT FROM\s+(.+?)(?:\s+ON\b|,)""",
                                                                                    gives = text("$1"),
                                                                                ),
                                                                                Case(
                                                                                    matches = """(?i)^INTEREST\b""",
                                                                                    gives = text("Santander Interest"),
                                                                                ),
                                                                                Case(
                                                                                    matches = """(?i)^LOAN\b""",
                                                                                    gives = text("Santander Loan"),
                                                                                ),
                                                                            ),
                                                                    ),
                                                                    text("{Payee}"),
                                                                    text("{Transfer Account}"),
                                                                    text("{Category}"),
                                                                ),
                                                        ),
                                                    ),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )
