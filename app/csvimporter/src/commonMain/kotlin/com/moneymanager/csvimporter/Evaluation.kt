package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.regex.PortableRegex
import com.moneymanager.regex.compileRegex
import com.moneymanager.regex.firstMatch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** What a strategy compiles once for all of its rows: patterns, templates and time formats. */
class Compiled {
    private val regexes = HashMap<String, PortableRegex>()
    private val templates = HashMap<String, List<Segment>>()
    private val formats = HashMap<String, TimeFormat>()
    private val zones = HashMap<String, TimeZone?>()

    fun regex(pattern: String): PortableRegex = regexes.getOrPut(pattern) { compileRegex(pattern) }

    fun template(text: String): List<Segment> = templates.getOrPut(text) { segments(text) }

    fun format(spec: String): TimeFormat = formats.getOrPut(spec) { TimeFormat.of(spec) }

    fun zone(id: String): TimeZone? = zones.getOrPut(id) { runCatching { TimeZoneContext.System.get(id) }.getOrNull() }
}

sealed interface Segment {
    data class Literal(
        val text: String,
    ) : Segment

    data class Column(
        val name: String,
    ) : Segment
}

/** `"{Payee} {Reference}"` as text and columns. */
fun segments(template: String): List<Segment> {
    val segments = mutableListOf<Segment>()
    var at = 0
    while (at < template.length) {
        val open = template.indexOf('{', at)
        val close = if (open < 0) -1 else template.indexOf('}', open)
        if (open < 0 || close < 0) {
            segments += Segment.Literal(template.substring(at))
            break
        }
        if (open > at) segments += Segment.Literal(template.substring(at, open))
        segments += Segment.Column(template.substring(open + 1, close))
        at = close + 1
    }
    return segments
}

/** The columns a value reads, other than the reader's `@` names. */
internal fun Value.columns(): List<String> =
    when (this) {
        is Value.Text -> segments(template).filterIsInstance<Segment.Column>().map { it.name }
        is Value.FirstOf -> values.flatMap { it.columns() }
        is Value.Cases -> read.columns() + cases.flatMap { it.gives.columns() }
        is Value.Sum -> sum.flatMap { it.columns() }
        is Value.Product -> product.flatMap { it.columns() }
        is Value.Minor -> minor.columns() + of.columns()
        is Value.Time -> read.columns() + zone?.columns().orEmpty() + yearFrom?.columns().orEmpty()
    }

/** One row's values, seen through what the rules so far have [sets]. */
class Evaluation(
    private val row: Row,
    private val sets: Map<String, Fact<String>>,
    private val compiled: Compiled,
) {
    private fun lookup(name: String): List<Fact<String>> = sets[name]?.let { listOf(it) } ?: row.read(name)

    /** Every value [value] has: more than one only where a path reads all of a list. */
    fun all(value: Value): List<Fact<String>> =
        when (value) {
            is Value.Text -> {
                template(value.template)
            }

            is Value.FirstOf -> {
                value.values
                    .asSequence()
                    .map { all(it) }
                    .firstOrNull { it.isNotEmpty() }
                    .orEmpty()
            }

            is Value.Cases -> {
                all(value.read).mapNotNull { case(it, value.cases) }
            }

            is Value.Sum, is Value.Product -> {
                listOfNotNull(amount(value)?.let { Fact(it.value.toString(), it.places) })
            }

            is Value.Minor -> {
                listOfNotNull(amount(value)?.let { Fact(it.value.toString(), it.places) })
            }

            is Value.Time -> {
                if (value.asDate) listOfNotNull(day(value)) else all(value.read)
            }
        }

    /** What [value] says, with the values of a whole list joined. */
    fun text(value: Value): Fact<String>? {
        val all = all(value)
        return when (all.size) {
            0 -> null
            1 -> all.single()
            else -> Fact(all.joinToString(", ") { it.value }, all.flatMap { it.places })
        }
    }

    private fun template(template: String): List<Fact<String>> {
        var results = listOf(Fact("", emptyList()))
        for (segment in compiled.template(template)) {
            results =
                when (segment) {
                    is Segment.Literal -> {
                        results.map { Fact(it.value + segment.text, it.places) }
                    }

                    is Segment.Column -> {
                        val values = lookup(segment.name)
                        if (values.isEmpty()) return emptyList()
                        results.flatMap { done -> values.map { Fact(done.value + it.value, done.places + it.places) } }
                    }
                }
        }
        return results.filter { it.value.isNotBlank() }
    }

    private fun case(
        read: Fact<String>,
        cases: List<Case>,
    ): Fact<String>? {
        for (case in cases) {
            val match = compiled.regex(case.matches).firstMatch(read.value) ?: continue
            val gives = text(case.gives) ?: return null
            val text =
                GROUP_REFERENCE.replace(gives.value) { reference ->
                    val [number, name] = reference.destructured
                    val group =
                        if (number.isNotEmpty()) {
                            match.groups[number.toInt()]
                        } else {
                            (match.groups as? MatchNamedGroupCollection)
                                ?.get(name)
                        }
                    group?.value.orEmpty()
                }
            return Fact(text, read.places + gives.places).takeIf { text.isNotBlank() }
        }
        return null
    }

    fun amount(value: Value): Fact<BigDecimal>? =
        when (value) {
            is Value.Sum -> {
                val parts = value.sum.mapNotNull { amount(it) }
                parts
                    .takeIf {
                        it.isNotEmpty()
                    }?.let { Fact(it.fold(BigDecimal.ZERO) { sum, part -> sum + part.value }, it.flatMap { part -> part.places }) }
            }

            is Value.Product -> {
                val parts = value.product.map { amount(it) ?: return null }
                parts
                    .takeIf { it.isNotEmpty() }
                    ?.let {
                        Fact(
                            it.drop(1).fold(it.first().value) { product, part -> product * part.value },
                            it.flatMap { part -> part.places },
                        )
                    }
            }

            is Value.Minor -> {
                val minor = text(value.minor) ?: return null
                val currency = text(value.of) ?: return null
                val whole = parseAmount(minor.value) ?: return null
                Fact(whole.movePointLeft(minorUnitDecimals(currency.value)), minor.places + currency.places)
            }

            else -> {
                text(value)?.let { fact -> parseAmount(fact.value)?.let { Fact(it, fact.places) } }
            }
        }

    /** A time; a value that isn't a [Value.Time] is never one. */
    fun time(value: Value): Fact<EventTime>? {
        if (value !is Value.Time) return null
        val text = text(value.read) ?: return null
        val zone = value.zone?.let { zone -> text(zone)?.let { compiled.zone(it.value.trim()) } ?: return null } ?: TimeZone.UTC
        val yearFrom =
            value.yearFrom?.let { from ->
                when (val time = time(from)?.value) {
                    is EventTime.DateOnly -> time.date
                    is EventTime.Exact -> time.instant.toLocalDateTime(TimeZone.UTC).date
                    null -> return null
                }
            }
        val time = value.formats.firstNotNullOfOrNull { compiled.format(it).parse(text.value, zone, yearFrom) } ?: return null
        val start =
            value.yearStart?.let { start ->
                val date =
                    when (time) {
                        is EventTime.DateOnly -> time.date
                        is EventTime.Exact -> time.instant.toLocalDateTime(zone).date
                    }
                val thisYear = LocalDate.parse("${date.year}-$start")
                if (thisYear <= date) thisYear else LocalDate.parse("${date.year - 1}-$start")
            }
        return Fact(start?.let { EventTime.DateOnly(it) } ?: time, text.places)
    }

    private fun day(value: Value.Time): Fact<String>? =
        time(value)?.let { fact ->
            val date =
                when (val time = fact.value) {
                    is EventTime.Exact -> time.instant.toLocalDateTime(TimeZone.UTC).date
                    is EventTime.DateOnly -> time.date
                }
            Fact(date.toString(), fact.places)
        }

    /** A time as an instant: a date counts from its start, in UTC. */
    fun instant(value: Value): Fact<Instant>? =
        time(value)?.let { fact ->
            when (val time = fact.value) {
                is EventTime.Exact -> Fact(time.instant, fact.places)
                is EventTime.DateOnly -> Fact(time.date.atStartOfDayIn(TimeZone.UTC), fact.places)
            }
        }

    fun holds(condition: Condition): Boolean {
        val values = all(condition.value)
        val isAny = condition.isAny
        val matches = condition.matches
        val holds =
            when {
                isAny != null -> {
                    val wanted =
                        isAny
                            .flatMap { all(it) }
                            .map { it.value.trim() }
                            .toSet()
                    values.any { it.value.trim() in wanted }
                }

                matches != null -> {
                    val regex = compiled.regex(matches)
                    values.any { regex.containsMatchIn(it.value) }
                }

                condition.blank != null -> {
                    values.isEmpty() == condition.blank
                }

                condition.sign != null -> {
                    values.any { fact ->
                        val amount = parseAmount(fact.value) ?: return@any false
                        if (condition.sign == Sign.NEGATIVE) amount < BigDecimal.ZERO else amount > BigDecimal.ZERO
                    }
                }

                else -> {
                    false
                }
            }
        return holds != condition.not
    }

    private companion object {
        val GROUP_REFERENCE = Regex("""\$(?:(\d+)|\{(\w+)\})""")
    }
}

/**
 * An amount as statements write it: `1,234.50`, `£12.00`, `-12`, `(12.00)` for minus 12, and `--12` for 12, which a template
 * such as `"-{Paid out}"` makes of a negative column.
 */
internal fun parseAmount(text: String): BigDecimal? {
    var body = text.trim().filterNot { it == ',' || it.isWhitespace() || it in CURRENCY_SIGNS }
    var negative = false
    if (body.startsWith('(') && body.endsWith(')')) {
        negative = true
        body = body.substring(1, body.length - 1)
    }
    while (body.isNotEmpty() && (body[0] == '-' || body[0] == '+')) {
        if (body[0] == '-') negative = !negative
        body = body.substring(1)
    }
    if (!AMOUNT.matches(body)) return null
    val amount = runCatching { BigDecimal(body) }.getOrNull() ?: return null
    return if (negative) -amount else amount
}

private const val CURRENCY_SIGNS = "£$€¥"
private val AMOUNT = Regex("""(?:\d+(\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?""")

/** How many decimals an amount of [currency] has in ISO 4217: two, except for these. */
internal fun minorUnitDecimals(currency: String): Int =
    when (currency.trim().uppercase()) {
        in ZERO_DECIMALS -> 0
        in THREE_DECIMALS -> THREE
        in FOUR_DECIMALS -> FOUR
        else -> TWO
    }

private const val TWO = 2
private const val THREE = 3
private const val FOUR = 4

private val ZERO_DECIMALS =
    setOf("BIF", "CLP", "DJF", "GNF", "ISK", "JPY", "KMF", "KRW", "PYG", "RWF", "UGX", "UYI", "VND", "VUV", "XAF", "XOF", "XPF")
private val THREE_DECIMALS = setOf("BHD", "IQD", "JOD", "KWD", "LYD", "OMR", "TND")
private val FOUR_DECIMALS = setOf("CLF", "UYW")
