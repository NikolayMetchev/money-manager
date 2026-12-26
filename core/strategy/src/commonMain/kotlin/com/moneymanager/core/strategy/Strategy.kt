package com.moneymanager.core.strategy

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A strategy: one kind of file, or one provider's API, read into import batches. It is data, a JSON document a person can
 * edit, save to a file and give to someone else (docs/v2/design/import-engine/strategies.md). [StrategyJson] reads and
 * writes it, refusing any field it doesn't know, and [problems] says what else is wrong in it.
 */
@Serializable
data class Strategy(
    val name: String,
    /** Whose files these are: 'Santander'. A general format, such as QIF, has none. */
    val institution: String? = null,
    /** How to recognise its files. A strategy for an API has none, but [api] and [requests]. */
    val recognise: Recognise? = null,
    val api: Api? = null,
    /** What to ask an API for. An item of a response is a row for the request's own rules. */
    val requests: List<Request> = emptyList(),
    /** Rules over the lines of a PDF's text, or the lines above a table's heading, that make rows. */
    val text: List<Rule> = emptyList(),
    /** For a SQLite file, the one `SELECT` whose result is the rows. */
    val query: String? = null,
    /** For a SQLite file, which rows of which tables each row of [query] came from, by key. */
    val rowsFrom: Map<
        String,
        @Serializable(with = OneOrManySerializer::class)
        List<Map<String, Value>>,
    > = emptyMap(),
    val rules: List<Rule> = emptyList(),
    /** The order of lines by name, where giving before receiving isn't enough. */
    val order: List<String> = emptyList(),
    val settings: Settings = Settings(),
    /** The name of the program whose files these are, if they are only compared with ours and never counted. */
    val comparison: String? = null,
)

@Serializable
data class Settings(
    /** In business days. */
    val matchingWindow: Int? = null,
)

@Serializable
enum class FileKind {
    @SerialName("csv")
    CSV,

    @SerialName("excel")
    EXCEL,

    @Suppress("unused") // The serialised format accepts QIF.
    @SerialName("qif")
    QIF,

    @Suppress("unused") // The serialised format accepts OFX.
    @SerialName("ofx")
    OFX,

    @SerialName("pdf")
    PDF,

    @SerialName("sqlite")
    SQLITE,
}

@Serializable
data class Recognise(
    val kind: FileKind,
    /** A file must have all of these, and none that is in neither these nor [optional]. */
    val columns: List<String> = emptyList(),
    val optional: List<String> = emptyList(),
    /** Each must hold for at least one row. */
    @SerialName("if")
    val conditions: List<Condition> = emptyList(),
    /** The sheet of an Excel file. */
    val sheet: String? = null,
    /** The tables a SQLite file must have. */
    val tables: List<String> = emptyList(),
)

@Serializable
data class Rule(
    val name: String? = null,
    @SerialName("if")
    val conditions: List<Condition> = emptyList(),
    val then: Then,
)

/** What a rule fills in. Everything but [set], [record], [skip], [capture] and [row] is a part of a record. */
@Serializable
data class Then(
    val time: Value? = null,
    val description: Value? = null,
    val identifiers: Map<String, Value> = emptyMap(),
    val refundOf: Map<String, Value> = emptyMap(),
    val fillOf: Map<String, Value> = emptyMap(),
    val attributes: Map<String, Value> = emptyMap(),
    val lines: Map<String, LinePart> = emptyMap(),
    val void: Value? = null,
    val gaps: List<GapPart> = emptyList(),
    val allBalances: Boolean? = null,
    /** The days that the record pays for, as a payslip states them. */
    val payPeriod: PayPeriodPart? = null,
    val account: AccountPart? = null,
    val person: PersonPart? = null,
    val order: OrderPart? = null,
    val set: Map<String, Value> = emptyMap(),
    val record: RecordKey? = null,
    val skip: Value? = null,
    /** Text rules only: a pattern whose named groups become values of a row. */
    val capture: String? = null,
    /** Text rules only: which row the captured values belong to. */
    val row: TextRow? = null,
)

@Serializable
enum class TextRow {
    /** A new row, which starts at this line. */
    @SerialName("new")
    NEW,

    /** The row above. */
    @SerialName("same")
    SAME,

    /** All rows of the file, or of the document that the line is in. */
    @SerialName("every")
    EVERY,

    /**
     * All rows of another document, which begins at this line: what holds for every row starts again from here, so a file
     * of several documents can be read.
     */
    @SerialName("document")
    DOCUMENT,
}

@Serializable
enum class LineIs {
    @SerialName("own")
    OWN,

    @SerialName("claimed")
    CLAIMED,

    @SerialName("fee")
    FEE,

    @SerialName("balance")
    BALANCE,

    @SerialName("worth")
    WORTH,

    @SerialName("total")
    TOTAL,
}

@Serializable
data class LinePart(
    @SerialName("is")
    val standing: LineIs? = null,
    @Serializable(with = LineAccountSerializer::class)
    val account: LineAccountPart? = null,
    val asset: AssetPart? = null,
    /** Above zero if the account receives it. */
    val amount: Value? = null,
    /** For a fee, the line whose account was charged. */
    val feeOf: String? = null,
    /** One side of a trade. */
    val exchanged: Boolean? = null,
    /** It isn't a line but part of the line of this name: a sub-leg. */
    val partOf: String? = null,
    val description: Value? = null,
    /** What a line counts towards, in the words of a stated total. A total is of one figure. */
    val figures: List<FigurePart> = emptyList(),
    /** For a balance or a worth, when it held. */
    val at: Value? = null,
    /** For a total, the period it covers. */
    val period: PeriodPart? = null,
)

@Serializable
data class FigurePart(
    val subject: Value,
    val figure: Value,
)

/**
 * The days that a record pays for: the [month] or [week] of the year that it states, else its [payDay] alone. A [number]
 * that doesn't say which of the two it counts is the one that is nearer to the pay day. The year is the one that began last
 * on [yearStart] (MM-dd), on or before the pay day, and without it the calendar year.
 */
@Serializable
data class PayPeriodPart(
    val payDay: Value,
    val yearStart: Value? = null,
    val month: Value? = null,
    val week: Value? = null,
    val number: Value? = null,
)

@Serializable
data class PeriodPart(
    val from: Value,
    val to: Value,
)

/** `"chosen"`: the file doesn't say, and a person chooses. Otherwise what the source says about the account. */
sealed interface LineAccountPart {
    data object Chosen : LineAccountPart

    data class Described(
        val account: AccountPart,
    ) : LineAccountPart
}

@Serializable
data class AccountPart(
    val name: Value? = null,
    val bank: BankPart? = null,
    val iban: Value? = null,
    val cardLastFour: Value? = null,
    val ids: Map<String, Value> = emptyMap(),
    val sharedIds: Map<String, Value> = emptyMap(),
    val owner: PersonPart? = null,
    /** Patterns for how others write that money goes through this account. Only for the source's own. */
    val through: List<String> = emptyList(),
)

@Serializable
data class BankPart(
    val country: Value,
    /** Left out when the source writes the account number alone. */
    val code: Value? = null,
    val number: Value,
)

@Serializable
data class PersonPart(
    val name: Value? = null,
    val ids: Map<String, Value> = emptyMap(),
)

@Serializable
data class AssetPart(
    val currency: Value? = null,
    val ticker: Value? = null,
    val name: Value? = null,
    val ids: Map<String, Value> = emptyMap(),
    val sharedIds: Map<String, Value> = emptyMap(),
)

@Serializable
enum class GapKindPart {
    @SerialName("part")
    PART,

    @Suppress("unused") // The serialised format accepts event gaps.
    @SerialName("event")
    EVENT,
}

@Serializable
data class GapPart(
    val name: String,
    val kind: GapKindPart,
)

@Serializable
data class OrderPart(
    val number: Map<String, Value> = emptyMap(),
    val account: AccountPart? = null,
    val placed: Value? = null,
    /** `buy` or `sell`. */
    val side: Value? = null,
    val asset: AssetPart? = null,
    val against: AssetPart? = null,
    /** `open`, `filled`, `partly filled`, `cancelled` or `rejected`. */
    val state: Value? = null,
    val quantity: Value? = null,
    val quantityAgainst: Value? = null,
    /** Blank or zero means any price. */
    val limit: Value? = null,
)

/** Rows with the same key are one record; with [within], only rows that many seconds apart or closer. */
@Serializable(with = RecordKeySerializer::class)
data class RecordKey(
    val key: Value,
    val within: Int? = null,
)

/**
 * A condition on a value: exactly one of [isAny], [matches], [blank] and [sign]. [not] turns it round. A column the file
 * doesn't have is blank.
 */
@Serializable
data class Condition(
    val value: Value,
    @SerialName("is")
    @Serializable(with = OneOrManySerializer::class)
    val isAny: List<Value>? = null,
    val matches: String? = null,
    val blank: Boolean? = null,
    val sign: Sign? = null,
    val not: Boolean = false,
)

@Serializable
enum class Sign {
    @Suppress("unused") // The serialised format accepts a positive sign.
    @SerialName("+")
    POSITIVE,

    @SerialName("-")
    NEGATIVE,
}
