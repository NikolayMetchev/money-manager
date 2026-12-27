package com.moneymanager.csvimporter

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.OrderPart
import com.moneymanager.domain.model.rules.PayPeriodPart
import com.moneymanager.domain.model.rules.PersonPart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.regex.compileRegex
import kotlinx.datetime.LocalDate

/**
 * What is wrong with this strategy, each saying where: a pattern that isn't valid, a column that the file can't have, a line
 * that nothing says is a fee or a claim or anything else. Empty if nothing is. Unknown fields never get this far:
 * [StrategyJson] refuses them.
 */
fun Strategy.problems(): List<Problem> = StrategyChecker(this).check()

private class StrategyChecker(
    val strategy: Strategy,
) {
    private val problems = mutableListOf<Problem>()

    // The named rule being checked, so that its problems can say its name.
    private var named: Pair<String, String>? = null

    private fun fail(
        path: String,
        message: String,
    ) {
        val rule = named?.takeIf { path.startsWith(it.first) }?.second
        problems += Problem(path, message, rule)
    }

    private val recognise = strategy.recognise ?: Recognise(FileKind.CSV)

    /**
     * What a rule may read: the file's columns, what rules set, what text rules capture, and the reader's own names. Anything
     * for an API, a SQLite file, or a PDF whose columns its text rules make.
     */
    private val readable: Set<String>? =
        if (strategy.recognise == null || recognise.kind == FileKind.SQLITE || columnsFromText()) {
            null
        } else {
            recognise.columns.toSet() + recognise.optional + strategy.textNames()
        }

    /** A PDF whose text rules make its columns. */
    private fun columnsFromText() = recognise.columns.isEmpty() && strategy.text.isNotEmpty()

    private val sets = (strategy.rules + strategy.text + strategy.requests.flatMap { it.rules }).flatMap { it.then.set.keys }.toSet()

    fun check(): List<Problem> {
        if (strategy.name.isBlank()) fail(NAME_PATH, "The strategy has no name")
        if (strategy.recognise ==
            null
        ) {
            ApiChecker(strategy, ::fail, ::checkCondition, ::checkValue, ::checkTime).check()
        } else {
            checkRecognise()
        }
        if (strategy.recognise != null && (strategy.api != null || strategy.requests.isNotEmpty())) {
            fail("recognise", "a strategy is for files or for an API, not both")
        }
        strategy.text.forEachIndexed { index, rule -> checkRule("text", index, rule, text = true) }
        strategy.rules.forEachIndexed { index, rule -> checkRule("rules", index, rule, text = false) }
        checkLines("", strategy.rules)
        strategy.requests.forEachIndexed { index, request ->
            request.rules.forEachIndexed { i, rule -> checkRule("requests[$index].rules", i, rule, text = false) }
            checkLines("requests[$index].", request.rules)
        }
        strategy.settings.matchingWindow?.let { if (it < 0) fail("settings.matchingWindow", "a number of days can't be below zero") }
        return problems
    }

    private fun checkRecognise() {
        val tabular = recognise.kind != FileKind.SQLITE && recognise.kind != FileKind.PDF
        val queryProblem = strategy.query?.let { query -> runCatching { oneSelect(query) }.exceptionOrNull()?.message }
        when {
            tabular && recognise.columns.isEmpty() -> {
                fail("recognise.columns", "a ${recognise.kind.label()} file is recognised by its columns")
            }

            recognise.kind == FileKind.SQLITE && recognise.tables.isEmpty() -> {
                fail("recognise.tables", "a SQLite file is recognised by its tables")
            }

            recognise.kind == FileKind.SQLITE && strategy.query.isNullOrBlank() -> {
                fail("query", "a SQLite file is read with a query")
            }

            recognise.kind == FileKind.SQLITE && queryProblem != null -> {
                fail("query", queryProblem)
            }

            recognise.kind == FileKind.PDF && strategy.text.isEmpty() -> {
                fail("text", "a PDF is read with text rules, which make its rows")
            }

            recognise.kind == FileKind.PDF && recognise.columns.isEmpty() && recognise.conditions.isEmpty() -> {
                fail("recognise", "a PDF is recognised by the columns its text rules capture, or by if")
            }
        }
        if (recognise.kind != FileKind.SQLITE) {
            if (strategy.query != null) fail("query", "only a SQLite file is read with a query")
            if (strategy.rowsFrom.isNotEmpty()) fail("rowsFrom", "only a SQLite file's rows come from tables")
            if (recognise.tables.isNotEmpty()) fail("recognise.tables", "only a SQLite file has tables")
        }
        if (recognise.sheet != null && recognise.kind != FileKind.EXCEL) fail("recognise.sheet", "only an Excel file has sheets")
        if (strategy.text.isNotEmpty() && recognise.kind !in TEXT_KINDS) {
            fail("text", "only a PDF, or the lines above a table, are read with text rules")
        }
        recognise.optional.filter { it in recognise.columns }.forEach { fail("recognise.optional", "\"$it\" is in columns already") }
        recognise.conditions.forEachIndexed { index, condition -> checkCondition("recognise.if[$index]", condition) }
        strategy.rowsFrom.forEach { [table, keys] ->
            keys.forEachIndexed { index, key -> key.values.forEach { checkValue("rowsFrom.$table[$index]", it) } }
        }
    }

    private fun checkRule(
        list: String,
        index: Int,
        rule: Rule,
        text: Boolean,
    ) {
        val where = "$list[$index]"
        named = rule.name?.let { where to it }
        val then = rule.then
        val at = "$where.then"
        rule.conditions.forEachIndexed { i, condition -> checkCondition("$where.if[$i]", condition) }
        if (text) {
            then.capture?.let { checkPattern("$at.capture", it) }
            if (then.row != null && then.capture == null && then.set.isEmpty()) fail("$at.row", "there is nothing to put in the row")
            val parts = then.copy(capture = null, row = null, set = emptyMap(), skip = null)
            if (parts != Then()) fail(where, "a text rule only captures and sets values; the other rules fill in records")
        } else {
            if (then.capture != null) fail("$at.capture", "only a text rule captures")
            if (then.row != null) fail("$at.row", "only a text rule makes rows")
        }
        val columns = recognise.columns.toSet() + recognise.optional
        then.set.forEach { [name, value] ->
            if (name in columns) fail("$at.set.$name", "\"$name\" is a column, and a column always holds what the file says")
            checkValue("$at.set.$name", value)
        }
        then.time?.let { checkTime("$at.time", it) }
        then.description?.let { checkValue("$at.description", it) }
        then.void?.let { checkValue("$at.void", it) }
        then.skip?.let { checkValue("$at.skip", it) }
        mapOf("identifiers" to then.identifiers, "refundOf" to then.refundOf, "fillOf" to then.fillOf, "attributes" to then.attributes)
            .forEach { [part, values] -> values.forEach { [name, value] -> checkValue("$at.$part.$name", value) } }
        if (then.fillOf.size > 1) fail("$at.fillOf", "a trade fills one order")
        then.lines.forEach { [name, line] -> checkLine("$at.lines.$name", line) }
        then.payPeriod?.let { checkPayPeriod("$at.payPeriod", it) }
        then.account?.let { checkAccount("$at.account", it) }
        then.person?.let { checkPerson("$at.person", it) }
        then.order?.let { checkOrder("$at.order", it) }
        then.record?.let { record ->
            checkValue("$at.record", record.key)
            if (record.within?.let { it <= 0 } == true) fail("$at.record.within", "a number of seconds above zero")
        }
        named = null
    }

    private fun checkPayPeriod(
        where: String,
        part: PayPeriodPart,
    ) {
        checkTime("$where.payDay", part.payDay)
        part.yearStart?.let { checkValue("$where.yearStart", it) }
        part.number?.let { checkValue("$where.number", it) }
        part.month?.let { checkValue("$where.month", it) }
        part.week?.let { checkValue("$where.week", it) }
    }

    private fun checkYearStart(
        where: String,
        date: String,
    ) {
        if (runCatching { LocalDate.parse("2001-$date") }.isFailure) {
            fail(where, "use a month and day that occur every year (MM-dd)")
        }
    }

    private fun checkLine(
        where: String,
        line: LinePart,
    ) {
        (line.account as? LineAccountPart.Described)?.let { checkAccount("$where.account", it.account) }
        line.asset?.let { checkAsset("$where.asset", it) }
        line.amount?.let { checkAmount("$where.amount", it) }
        line.description?.let { checkValue("$where.description", it) }
        line.figures.forEachIndexed { index, figure ->
            checkValue("$where.figures[$index].subject", figure.subject)
            checkValue("$where.figures[$index].figure", figure.figure)
        }
        line.at?.let { checkTime("$where.at", it) }
        line.period?.let {
            checkTime("$where.period.from", it.from)
            checkTime("$where.period.to", it.to)
        }
        if (line.feeOf != null && line.standing != null &&
            line.standing != LineIs.FEE
        ) {
            fail("$where.feeOf", "only a fee is charged to a line")
        }
        if (line.at != null && line.standing != null && line.standing !in setOf(LineIs.BALANCE, LineIs.WORTH)) {
            fail("$where.at", "only a balance or a worth holds at a time")
        }
        if (line.period != null && line.standing != null &&
            line.standing != LineIs.TOTAL
        ) {
            fail("$where.period", "only a total covers a period")
        }
        if (line.account == LineAccountPart.Chosen && line.standing != null && line.standing !in OWN_ACCOUNT) {
            fail("$where.account", "only the source's own account can be chosen")
        }
    }

    /** Every line is given its standing by some rule, and names only lines that exist. */
    private fun checkLines(
        at: String,
        rules: List<Rule>,
    ) {
        val all = rules.flatMap { rule -> rule.then.lines.entries }.groupBy({ it.key }, { it.value })
        for ([name, parts] in all) {
            if (parts.all { it.standing == null } &&
                parts.none { it.partOf != null }
            ) {
                fail("${at}lines.$name", "no rule says what the line is")
            }
            parts.mapNotNull { it.feeOf }.filter { it !in all }.forEach {
                fail("${at}lines.$name.feeOf", "there is no line called \"$it\"")
            }
            parts.mapNotNull { it.partOf }.filter { it !in all }.forEach {
                fail("${at}lines.$name.partOf", "there is no line called \"$it\"")
            }
        }
        if (at.isEmpty()) strategy.order.filter { it !in all }.forEach { fail("order", "there is no line called \"$it\"") }
    }

    private fun checkAccount(
        where: String,
        account: AccountPart,
    ) {
        account.name?.let { checkValue("$where.name", it) }
        account.bank?.let { bank ->
            checkValue("$where.bank.country", bank.country)
            bank.code?.let { checkValue("$where.bank.code", it) }
            checkValue("$where.bank.number", bank.number)
        }
        account.iban?.let { checkValue("$where.iban", it) }
        account.cardLastFour?.let { checkValue("$where.cardLastFour", it) }
        account.ids.forEach { [type, value] -> checkValue("$where.ids.$type", value) }
        account.sharedIds.forEach { [type, value] -> checkValue("$where.sharedIds.$type", value) }
        account.owner?.let { checkPerson("$where.owner", it) }
        account.through.forEachIndexed { index, pattern -> checkPattern("$where.through[$index]", pattern) }
    }

    private fun checkPerson(
        where: String,
        person: PersonPart,
    ) {
        person.name?.let { checkValue("$where.name", it) }
        person.ids.forEach { [type, value] -> checkValue("$where.ids.$type", value) }
    }

    private fun checkAsset(
        where: String,
        asset: AssetPart,
    ) {
        asset.currency?.let { checkValue("$where.currency", it) }
        asset.ticker?.let { checkValue("$where.ticker", it) }
        asset.name?.let { checkValue("$where.name", it) }
        asset.ids.forEach { [type, value] -> checkValue("$where.ids.$type", value) }
        asset.sharedIds.forEach { [type, value] -> checkValue("$where.sharedIds.$type", value) }
    }

    private fun checkOrder(
        where: String,
        order: OrderPart,
    ) {
        if (order.number.size != 1) fail("$where.number", "an order has one number, by its type")
        order.number.values.forEach { checkValue("$where.number", it) }
        order.account?.let { checkAccount("$where.account", it) }
        order.placed?.let { checkTime("$where.placed", it) }
        order.side?.let { checkValue("$where.side", it) }
        order.asset?.let { checkAsset("$where.asset", it) }
        order.against?.let { checkAsset("$where.against", it) }
        order.state?.let { checkValue("$where.state", it) }
        order.quantity?.let { checkAmount("$where.quantity", it) }
        order.quantityAgainst?.let { checkAmount("$where.quantityAgainst", it) }
        order.limit?.let { checkAmount("$where.limit", it) }
    }

    fun checkCondition(
        where: String,
        condition: Condition,
    ) {
        checkValue("$where.value", condition.value)
        val tests = listOfNotNull(condition.isAny, condition.matches, condition.blank, condition.sign)
        if (tests.size != 1) fail(where, "a condition has one of is, matches, blank and sign")
        condition.isAny?.forEach { checkValue("$where.is", it) }
        condition.matches?.let { checkPattern("$where.matches", it) }
    }

    private fun checkTime(
        where: String,
        value: Value,
    ) {
        if (value !is Value.Time) {
            fail(where, """a time needs its formats: { "read": …, "formats": [ … ] }""")
            return
        }
        checkValue("$where.read", value.read)
        if (value.formats.isEmpty()) fail("$where.formats", "a time needs at least one format")
        value.formats.forEach { format ->
            try {
                TimeFormat.of(format)
            } catch (e: IllegalArgumentException) {
                fail("$where.formats", "${e.message}")
            }
        }
        value.zone?.let { checkValue("$where.zone", it) }
        value.yearFrom?.let { checkTime("$where.yearFrom", it) }
        value.yearStart?.let { checkYearStart("$where.yearStart", it) }
    }

    private fun checkAmount(
        where: String,
        value: Value,
    ) {
        if (value is Value.Time) fail(where, "a time isn't an amount")
        checkValue(where, value)
    }

    fun checkValue(
        where: String,
        value: Value,
    ) {
        when (value) {
            is Value.Time -> {
                // checkTime takes the times given where one is expected, so this one is text.
                if (value.asDate) checkTime(where, value) else fail(where, "a time can only be given where one is expected")
            }

            is Value.Cases -> {
                value.cases.forEachIndexed { index, case -> checkPattern("$where.cases[$index].matches", case.matches) }
                if (value.cases.isEmpty()) fail("$where.cases", "there are no cases")
            }

            is Value.Sum -> {
                if (value.sum.isEmpty()) fail("$where.sum", "there is nothing to add up")
            }

            is Value.Product -> {
                if (value.product.isEmpty()) fail("$where.product", "there is nothing to multiply")
            }

            is Value.FirstOf -> {
                if (value.values.isEmpty()) fail(where, "an empty list is always blank")
            }

            else -> {}
        }
        val readable = readable ?: return
        for (column in value.columns()) {
            if (!canRead(column, readable)) fail(where, "the file has no column \"$column\"")
        }
    }

    private fun canRead(
        column: String,
        readable: Set<String>,
    ): Boolean = column.startsWith("@") || column in sets || column in readable || (isPath(column) && recognise.columns.isEmpty())

    private fun checkPattern(
        where: String,
        pattern: String,
    ) {
        try {
            compileRegex(pattern)
        } catch (e: IllegalArgumentException) {
            fail(where, "\"$pattern\" isn't a valid pattern: ${e.message?.lineSequence()?.firstOrNull()}")
        }
    }
}

private val TEXT_KINDS = setOf(FileKind.PDF, FileKind.CSV, FileKind.EXCEL)

// The lines that are of the source's own account, which a person can choose.
private val OWN_ACCOUNT = setOf(LineIs.OWN, LineIs.BALANCE, LineIs.WORTH)

/** The names text rules capture or set. */
private fun Strategy.textNames(): Set<String> =
    text
        .flatMap { rule ->
            rule.then.capture
                ?.let { groupNames(it) }
                .orEmpty() + rule.then.set.keys
        }.toSet()

private fun FileKind.label() = name.lowercase().replaceFirstChar { it.uppercase() }.let { if (this == FileKind.CSV) "CSV" else it }
