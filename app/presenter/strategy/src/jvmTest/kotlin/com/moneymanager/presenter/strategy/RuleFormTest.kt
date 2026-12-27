package com.moneymanager.presenter.strategy

import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.csvimporter.OpenedFile
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MOST_STEPS = 500

/** [then] with one thing taken away through its form, or null if the form takes nothing away. */
private fun removeOne(then: Then): Then? {
    val slots = then.slots().asSequence()
    val removals =
        slots.map { slot ->
            when (slot) {
                is Slot.Values -> slot.change(null)
                is Slot.Named -> slot.change(slot.name, null)
                is Slot.Plain -> slot.change(null)
                is Slot.Choice -> slot.change(null)
                is Slot.Flag -> slot.change(null)
            }
        } + then.blocks().asSequence().mapNotNull { it.removed }
    return removals.firstOrNull { it != then }
}

/** What is left of [then] once everything that its form can take away is gone. */
private fun emptied(then: Then): Then {
    var left = then
    repeat(MOST_STEPS) { left = removeOne(left) ?: return left }
    return left
}

/** A rule with everything that the form can add, once. */
private fun everything(): Then {
    var then = Then()
    for (addition in Then().additions(textRule = false)) then = addition.add(then)
    val added = mutableSetOf<String>()
    repeat(MOST_STEPS) {
        val [block, addition] =
            then
                .blocks()
                .asSequence()
                .flatMap { block -> block.more.asSequence().map { block.key to it } }
                .firstOrNull { [key, more] -> "$key:${more.label}" !in added } ?: return then
        added += "$block:${addition.label}"
        then = addition.add(then)
    }
    return then
}

private const val FILE =
    """
    Date,Details,Out
    01/06/2026,CARD PAYMENT TO CORNER SHOP ON 1 JUN,8.40
    02/06/2026,CARD PAYMENT TO BAKER ON 2 JUN,3.10
    03/06/2026,INTEREST,-0.10
    """.trimIndent()

private val STRATEGY =
    StrategyJson.read(
        """
        {
          "name": "Example",
          "recognise": { "kind": "csv", "columns": ["Date", "Details", "Out"] },
          "rules": [
            { "name": "Interest", "if": [{ "value": "{Details}", "is": "INTEREST" }], "then": { "set": { "what": "Interest" } } },
            { "name": "Everything", "then": {
                "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"] },
                "description": ["{what}", "{Details}"],
                "lines": {
                  "own": { "is": "own", "account": "chosen", "asset": { "currency": "GBP" }, "amount": "-{Out}" },
                  "other": { "is": "claimed", "account": { "name": "{Details}" } }
                }
            } }
          ]
        }
        """.trimIndent(),
    )

private fun reading(strategy: Strategy = STRATEGY): ReadingView =
    runBlocking { OpenedFile(SourceFile("example.csv", FILE.encodeToByteArray())).sample(strategy).view() }

class RuleFormTest {
    @Test
    fun `everything that a rule of a built in strategy says can be taken away in its form`() {
        for (strategy in builtInStrategies) {
            val rules = strategy.rules + strategy.text + strategy.requests.flatMap { it.rules }
            for (rule in rules) assertEquals(Then(), emptied(rule.then), "${strategy.name}: ${rule.name}")
        }
    }

    @Test
    fun `everything that can be added is in the form and in the file and can be taken away`() {
        val then = everything()
        assertNotNull(
            then.order
                ?.account
                ?.bank
                ?.code,
        )
        assertNotNull(then.account?.owner)
        assertNotNull(then.payPeriod?.number)
        val line = then.lines.getValue("other")
        assertNotNull((line.account as LineAccountPart.Described).account.owner)
        assertTrue(
            line.figures.isNotEmpty() && line.exchanged == true && line.partOf != null && line.asset?.sharedIds?.isNotEmpty() == true,
        )
        val strategy = Strategy("Example", rules = listOf(Rule(then = then)))
        assertEquals(strategy, StrategyJson.parse(StrategyJson.write(strategy)))
        assertEquals(Then(), emptied(then))
    }

    @Test
    fun `a line is added with what it asks first and says what it is`() {
        val additions = Then().additions(textRule = false).associateBy { it.label }
        val own =
            additions
                .getValue("This account")
                .add(Then())
                .lines.values
                .single()
        val other =
            additions
                .getValue("The other side")
                .add(Then())
                .lines.values
                .single()
        assertEquals(LineIs.OWN to LineAccountPart.Chosen, own.standing to own.account)
        assertEquals(LineIs.CLAIMED, other.standing)
        val fee =
            additions
                .getValue("A fee")
                .add(additions.getValue("This account").add(Then()))
                .lines
                .getValue("fee")
        assertEquals("own", fee.feeOf)
    }

    @Test
    fun `an account of our own is chosen with the file or described`() {
        val line = LinePart(LineIs.OWN, LineAccountPart.Chosen)
        val then = Then(lines = mapOf("own" to line))
        val choice = then.slots().filterIsInstance<Slot.Choice>().first { it.label == "This account: account" }
        val described = choice.change(choice.options.last())
        assertTrue(described.lines.getValue("own").account is LineAccountPart.Described)
        val claimed = Then(lines = mapOf("other" to LinePart(LineIs.CLAIMED)))
        assertTrue(
            claimed
                .blocks()
                .single()
                .more
                .none {
                    it
                        .add(claimed)
                        .lines
                        .getValue("other")
                        .account == LineAccountPart.Chosen
                },
        )
    }

    @Test
    fun `a line is renamed wherever it is named`() {
        val rules =
            listOf(
                Rule(then = Then(lines = mapOf("fee" to LinePart(LineIs.FEE, feeOf = "own"), "own" to LinePart(LineIs.OWN)))),
                Rule(then = Then(lines = mapOf("own" to LinePart(partOf = "fee")))),
            )
        val strategy = Strategy("Example", rules = rules, order = listOf("own", "fee"))
        val renamed = strategy.renamedLine(RuleList.Records, "own", "main")
        assertEquals(
            listOf("fee", "main"),
            renamed.rules[0]
                .then.lines.keys
                .toList(),
        )
        assertEquals(
            "main",
            renamed.rules[0]
                .then.lines
                .getValue("fee")
                .feeOf,
        )
        assertEquals(listOf("main", "fee"), renamed.order)
        // One line can't become another of the same rule.
        assertEquals(strategy, strategy.renamedLine(RuleList.Records, "own", "fee"))
    }

    @Test
    fun `each value says what it gives on a row and where it took it from`() {
        val view = reading()
        val row = view.rows[0].row
        val time = Value.Time(Value.Text("{Date}"), listOf("dd/MM/yyyy"))
        assertEquals("On row 2: \"1 June 2026\", from Date", view.givenView(row, time, 1, ValueKind.TIME)?.inWords(2))
        val amount = view.givenView(row, Value.Text("-{Out}"), 1, ValueKind.MOVED)
        assertEquals("On row 2: \"-8.40\", money out, from Out", amount?.inWords(2))
        assertEquals("On row 2: blank", view.givenView(row, Value.Text("{Gone}"), 1, ValueKind.TEXT)?.inWords(2))
        // What an earlier rule set is seen, and only by the rules from it on.
        val interest = view.rows[2].row
        assertEquals("Interest", view.textOn(interest, Value.Text("{what}"), 1))
        assertEquals("Interest", view.textOn(interest, Value.Text("{what}"), 0))
        assertNull(view.textOn(row, Value.Text("{what}"), 1))
        assertEquals("Holds for 1 of 3 rows", view.holdsFor(STRATEGY.rules[0].conditions, 0))
    }

    @Test
    fun `formats that fit every date are suggested and day or month first is said`() {
        val view = reading()
        val advice = view.formatAdvice(Value.Time(Value.Text("{Date}"), listOf("yyyy-MM-dd")), 1)
        assertEquals(listOf("dd/MM/yyyy", "MM/dd/yyyy"), advice.fitting)
        assertEquals(0 to 3, advice.read to advice.rows)
        assertTrue(advice.eitherWay)
    }

    @Test
    fun `a pattern that is not one says why and a fitting one is found`() {
        assertNotNull(patternProblem("(a"))
        assertNull(patternProblem("^a+$"))
        assertTrue(patternFits("SHOP", "CORNER SHOP"))
    }

    @Test
    fun `a condition and a rule are made from a cell`() {
        val made = STRATEGY.withRuleForRows(RuleList.Records, "Details", "INTEREST")
        // Before the rule that always applies, which would otherwise have said it all.
        assertEquals(1, made.rule)
        assertEquals(
            "{Details} is INTEREST",
            made.strategy.rules[1]
                .conditions
                .single()
                .inWords(),
        )
        val added = STRATEGY.withCellCondition(RuleList.Records, 0, "Out", "")
        assertEquals(
            2,
            added.strategy.rules[0]
                .conditions.size,
        )
        assertEquals(
            "{Out} is blank",
            added.strategy.rules[0]
                .conditions[1]
                .inWords(),
        )
        assertTrue(cellCondition("Details", "a {b}").matches != null)
    }

    @Test
    fun `a cell is read as a date and a part of one is used`() {
        val dated = STRATEGY.withDateFrom(RuleList.Records, null, "Date", "MM/dd/yyyy")
        assertEquals(1, dated.rule)
        assertEquals(
            listOf("MM/dd/yyyy"),
            (
                dated.strategy.rules[1]
                    .then.time as Value.Time
            ).formats,
        )

        val cell = "CARD PAYMENT TO CORNER SHOP ON 1 JUN"
        val at = cell.indexOf("CORNER SHOP")
        val span = at..<at + "CORNER SHOP".length
        val used = STRATEGY.withPartOf(RuleList.Records, 1, "Details", cell, span, PartUse.OTHER_SIDE)
        val view = reading(used.strategy)
        val part =
            (
                used.strategy.rules[1]
                    .then.lines
                    .getValue("other")
                    .account as LineAccountPart.Described
            ).account.name
        assertEquals("BAKER", view.textOn(view.rows[1].row, assertNotNull(part), 1))
    }

    @Test
    fun `the sign of an amount is turned round`() {
        assertEquals(Value.Text("-{Out}"), turnedRound(Value.Text("{Out}")))
        assertEquals(Value.Text("{Out}"), turnedRound(Value.Text("-{Out}")))
        assertNull(turnedRound(Value.Sum(listOf(Value.Text("{Out}")))))
    }

    @Test
    fun `a brace offers the names that start as typed`() {
        assertEquals(listOf("Details" to "a {Details}"), completions("a {de", listOf("Date", "Details")))
        assertEquals(2, completions("{D", listOf("Date", "Details")).size)
        assertTrue(completions("{Date}", listOf("Date")).isEmpty())
    }
}

class RuleFormPartsTest {
    @Test
    fun `what is missing is named and given its kind`() {
        val added =
            Then()
                .additions(textRule = false)
                .first { it.label == "Something is missing" }
                .add(Then())
        val name = added.slots().filterIsInstance<Slot.Plain>().single()
        val named = name.change("Interest")
        val kind = named.slots().filterIsInstance<Slot.Choice>().single()
        assertEquals("Interest", named.gaps.single().name)
        assertEquals(
            kind.options.last(),
            kind
                .change(kind.options.last())
                .slots()
                .filterIsInstance<Slot.Choice>()
                .single()
                .chosen,
        )
    }

    @Test
    fun `a time zone taken from a column stays as it is saved`() {
        val time = Value.Time(Value.Text("{Date}"), listOf("dd/MM/yyyy"), zone = Value.Text("{Zone}"))
        val strategy = Strategy("Example", rules = listOf(Rule(then = Then(time = time))))
        assertEquals(strategy, StrategyJson.parse(StrategyJson.write(strategy)))
    }
}
