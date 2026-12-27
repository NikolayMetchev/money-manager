package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FigurePart
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.PayPeriodPart
import com.moneymanager.domain.model.rules.PeriodPart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.TYPED_PAY_MARK
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.TypedPayKind
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.text

private const val FIELD = """[^|]*?"""
private const val END = """ *\| *"""

private fun headerCapture(
    name: String,
    group: String,
): Rule = Rule(then = Then(capture = """^$name$END(?<$group>.*?)\s*$""", row = TextRow.EVERY))

private fun typedKind(kind: String) = Condition(value = text("{typed}"), isAny = listOf(text(kind)))

private fun isDocument(kind: TypedPayKind) = Condition(value = text("{document}"), isAny = listOf(text(kind.word)))

private fun typedTime(column: String) = Value.Time(read = text("{$column}"), formats = listOf("yyyy-MM-dd"))

private fun typedLine(standing: LineIs) =
    LinePart(
        standing = standing,
        account = described(AccountPart(name = text("{account}"))),
        asset = AssetPart(currency = text("{currency}")),
        amount = text("{amount}"),
        figures =
            listOf("{figure}", "{also}").map { FigurePart(subject = text("{employer} #{employee}"), figure = text(it)) },
    )

private fun employment(): Value = text("{employer} #{employee}")

/**
 * What [TypedPay.page] writes: pay that a person typed. It gives a payslip or a P60 the identifiers that the strategies for
 * printed ones give, so that a file which arrives later is one with it.
 */
val TYPED_PAY: Strategy
    get() =
        Strategy(
            name = "Typed pay",
            recognise =
                Recognise(
                    kind = FileKind.PDF,
                    columns = listOf("mark", "document", "employer", "employee", "date"),
                    conditions = listOf(Condition(value = text("{mark}"), blank = false)),
                ),
            text =
                listOf(
                    // A page can hold several documents, one after another.
                    Rule(then = Then(capture = """^(?<mark>$TYPED_PAY_MARK)\s*$""", row = TextRow.DOCUMENT)),
                    headerCapture("document", "document"),
                    headerCapture("employer", "employer"),
                    headerCapture("employee", "employee"),
                    headerCapture("date", "date"),
                    headerCapture("year start", "yearStart"),
                    headerCapture("month", "month"),
                    headerCapture("week", "week"),
                    headerCapture("Tax code", "taxCode"),
                    headerCapture("NI category", "niLetter"),
                    headerCapture("NI earnings at the lower limit", "niLower"),
                    headerCapture("NI earnings to the primary threshold", "niPrimary"),
                    headerCapture("NI earnings to the upper limit", "niUpper"),
                    Rule(
                        conditions = listOf(Condition(value = text("{mark}"), blank = false)),
                        then =
                            Then(
                                capture =
                                    """^line$END(?<account>$FIELD)$END(?<currency>$FIELD)$END(?<amount>$FIELD)""" +
                                        """$END(?<figure>$FIELD)(?: \+ (?<also>$FIELD))?$END(?<item>.*?)\s*$""",
                                row = TextRow.NEW,
                                set = mapOf("typed" to text("line")),
                            ),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{mark}"), blank = false)),
                        then =
                            Then(
                                capture =
                                    """^total$END(?<account>$FIELD)$END(?<currency>$FIELD)$END(?<amount>$FIELD)""" +
                                        """$END(?<figure>$FIELD)$END(?<from>$FIELD)$END(?<to>\S+)\s*$""",
                                row = TextRow.NEW,
                                set = mapOf("typed" to text("total")),
                            ),
                    ),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time = typedTime("date"),
                                attributes =
                                    mapOf(
                                        "Employment" to employment(),
                                        "Tax code" to text("{taxCode}"),
                                        "NI category" to text("{niLetter}"),
                                        "NI earnings at the lower limit" to text("{niLower}"),
                                        "NI earnings to the primary threshold" to text("{niPrimary}"),
                                        "NI earnings to the upper limit" to text("{niUpper}"),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A payslip",
                        conditions = listOf(isDocument(TypedPayKind.PAYSLIP)),
                        then =
                            Then(
                                record = RecordKey(text("{employer} #{employee} {date}")),
                                description = text("Payslip {employer}"),
                                identifiers = mapOf("Payslip" to text("{employer} #{employee} {date}")),
                                attributes = mapOf("Pay period" to firstOf(text("Month {month}"), text("Week {week}"))),
                                payPeriod =
                                    PayPeriodPart(
                                        payDay = typedTime("date"),
                                        yearStart = text("{yearStart}"),
                                        month = text("{month}"),
                                        week = text("{week}"),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A P60",
                        conditions = listOf(isDocument(TypedPayKind.P60)),
                        then =
                            Then(
                                record = RecordKey(text("{employer} #{employee} {date}")),
                                description = text("P60 {employer}"),
                                set =
                                    mapOf(
                                        "endYear" to
                                            Value.Cases(
                                                read = text("{date}"),
                                                cases = listOf(Case(matches = """^(\d{4})-""", gives = text("$1"))),
                                            ),
                                    ),
                                identifiers = mapOf("P60" to text("{employer} #{employee} {endYear}")),
                                attributes = mapOf("Tax year end" to text("{endYear}")),
                            ),
                    ),
                    Rule(
                        conditions = listOf(typedKind("line")),
                        then = Then(lines = mapOf("line" to typedLine(LineIs.CLAIMED).copy(description = text("{item}")))),
                    ),
                    Rule(
                        conditions = listOf(typedKind("total")),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "total" to
                                            typedLine(LineIs.TOTAL)
                                                .copy(period = PeriodPart(from = typedTime("from"), to = typedTime("to"))),
                                    ),
                            ),
                    ),
                ),
        )
