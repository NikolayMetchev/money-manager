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
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

internal val BARCLAYCARD_CSV: Strategy
    get() =
        Strategy(
            name = "Barclaycard CSV",
            institution = "Barclaycard",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns = listOf("Date", "Account/Card No", "Amount", "Subcategory", "Memo"),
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
                        name = "Merchant label",
                        then =
                            Then(
                                set =
                                    mapOf(
                                        "merchant" to
                                            Value.Cases(
                                                read = text("{Memo}"),
                                                cases = listOf(Case(matches = """^\s*(\S.*?)(?:\t| {2,}|$)""", gives = text("$1"))),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Merchant purchase or refund",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Subcategory}"),
                                    isAny = listOf(text("Payment received")),
                                    not = true,
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(account = named("{merchant}")))),
                    ),
                    Rule(
                        then =
                            Then(
                                time = Value.Time(read = text("{Date}"), formats = listOf("dd/MM/yyyy")),
                                description = text("{merchant}"),
                                attributes =
                                    mapOf(
                                        "barclaycard-card-number" to text("{Account/Card No}"),
                                        "Bank's category" to text("{Subcategory}"),
                                        "barclaycard-memo" to text("{Memo}"),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Barclaycard"),
                                                asset = AssetPart(currency = text("GBP")),
                                                amount = text("-{Amount}"),
                                            ),
                                        "other" to LinePart(standing = LineIs.CLAIMED),
                                    ),
                            ),
                    ),
                ),
        )

internal val BARCLAYCARD_OFX: Strategy
    get() =
        Strategy(
            name = "Barclaycard (OFX)",
            institution = "Barclaycard",
            recognise =
                Recognise(
                    kind = FileKind.OFX,
                    columns =
                        listOf(
                            "Date",
                            "Time",
                            "UTC Offset",
                            "User Date",
                            "Amount",
                            "Type",
                            "FITID",
                            "Reference",
                            "Check Number",
                            "Name",
                            "Memo",
                            "Currency",
                            "Original Currency",
                            "Exchange Rate",
                            "Account ID",
                            "Bank ID",
                            "Account Type",
                            "Institution",
                        ),
                    conditions = listOf(Condition(value = text("{FITID}"), matches = """^\d{17}$""")),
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
                        name = "Foreign amount and fee",
                        then =
                            Then(
                                set =
                                    mapOf(
                                        "foreign" to
                                            Value.Cases(
                                                read = text("{Memo}"),
                                                cases = listOf(Case(matches = """^\d+/([\d.,]+) """, gives = text("$1"))),
                                            ),
                                        "currency" to
                                            Value.Cases(
                                                read = text("{Memo}"),
                                                cases =
                                                    listOf(
                                                        Case(matches = """(?i)^\d+/[\d.,]+ EURO\b""", gives = text("EUR")),
                                                        Case(
                                                            matches = """(?i)^\d+/[\d.,]+ (?:U\.?S\.?|UNITED STATES) DOLLAR\b""",
                                                            gives = text("USD"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^\d+/[\d.,]+ (?:UK POUND|POUND STERLING)\b""",
                                                            gives = text("GBP"),
                                                        ),
                                                        Case(matches = """(?i)^\d+/[\d.,]+ CANADIAN DOLLAR\b""", gives = text("CAD")),
                                                        Case(matches = """(?i)^\d+/[\d.,]+ AUSTRALIAN DOLLAR\b""", gives = text("AUD")),
                                                        Case(matches = """(?i)^\d+/[\d.,]+ NEW ZEALAND DOLLAR\b""", gives = text("NZD")),
                                                        Case(matches = """(?i)^\d+/[\d.,]+ (?:JAPANESE YEN|YEN)\b""", gives = text("JPY")),
                                                        Case(matches = """(?i)^\d+/[\d.,]+ SWISS FRANC\b""", gives = text("CHF")),
                                                        Case(matches = """(?i)^\d+/[\d.,]+ (?:BULGARIAN LEV|LEV)\b""", gives = text("BGN")),
                                                        Case(
                                                            matches =
                                                                """(?i)^\d+/[\d.,]+ """ +
"""(?:POLISH ZLOTY|ZLOTY)\b""",
                                                            gives = text("PLN"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^\d+/[\d.,]+ (?:CZECH KORUNA|KORUNA)\b""",
                                                            gives = text("CZK"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^\d+/[\d.,]+ (?:SOUTH AFRICAN RAND|RAND)\b""",
                                                            gives = text("ZAR"),
                                                        ),
                                                        Case(
                                                            matches = """(?i)^\d+/[\d.,]+ (?:HONG KONG DOLLAR|HK DOLLAR)\b""",
                                                            gives = text("HKD"),
                                                        ),
                                                        Case(matches = """(?i)^\d+/[\d.,]+ SINGAPORE DOLLAR\b""", gives = text("SGD")),
                                                        Case(matches = """(?i)^\d+/[\d.,]+ (?:THAI BAHT|BAHT)\b""", gives = text("THB")),
                                                        Case(
                                                            matches =
                                                                """(?i)^\d+/[\d.,]+ """ +
"""(?:INDIAN RUPEE|RUPEE)\b""",
                                                            gives = text("INR"),
                                                        ),
                                                    ),
                                            ),
                                        "fee" to
                                            Value.Cases(
                                                read = text("{Memo}"),
                                                cases = listOf(Case(matches = """Transaction Fee £([\d.,]+)""", gives = text("$1"))),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Foreign fee included in the card amount",
                        conditions =
                            listOf(
                                Condition(value = text("{fee}"), blank = false),
                                Condition(value = text("{currency}"), blank = false),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "fee" to
                                            LinePart(
                                                standing = LineIs.FEE,
                                                feeOf = "own",
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{fee}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Foreign refund",
                        conditions =
                            listOf(
                                Condition(value = text("{foreign}"), blank = false),
                                Condition(value = text("{currency}"), blank = false),
                                Condition(value = text("{currency}"), isAny = listOf(text("{Currency}")), not = true),
                                Condition(value = text("{Amount}"), sign = Sign.POSITIVE),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(amount = text("-{foreign}")))),
                    ),
                    Rule(
                        name = "Foreign purchase or refund",
                        conditions =
                            listOf(
                                Condition(value = text("{foreign}"), blank = false),
                                Condition(value = text("{currency}"), blank = false),
                                Condition(value = text("{currency}"), isAny = listOf(text("{Currency}")), not = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to LinePart(exchanged = true),
                                        "other" to
                                            LinePart(
                                                asset = AssetPart(currency = text("{currency}")),
                                                exchanged = true,
                                                amount = text("{foreign}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Merchant purchase or refund",
                        conditions = listOf(Condition(value = text("{Name}"), matches = """(?i)^payment\b""", not = true)),
                        then = Then(lines = mapOf("other" to LinePart(account = named("{Name}")))),
                    ),
                    Rule(
                        then =
                            Then(
                                time = Value.Time(read = text("{Date}"), formats = listOf("yyyy-MM-dd")),
                                description = text("{Name}"),
                                identifiers = mapOf("barclaycard-fitid" to text("{FITID}")),
                                attributes =
                                    mapOf(
                                        "Foreign amount" to text("{foreign}"),
                                        "Foreign fee" to text("{fee}"),
                                        "Memo" to text("{Memo}"),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Barclaycard"),
                                                asset = AssetPart(currency = text("{Currency}")),
                                                amount = text("{Amount}"),
                                            ),
                                        "other" to LinePart(standing = LineIs.CLAIMED),
                                    ),
                            ),
                    ),
                ),
        )
