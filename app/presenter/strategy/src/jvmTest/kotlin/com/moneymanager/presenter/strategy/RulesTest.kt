package com.moneymanager.presenter.strategy

import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val EMPTY = Strategy("Example")

private fun rule(name: String) = Rule(name = name, then = Then())

private fun Strategy.names() = rules.map { it.name }

class RulesTest {
    @Test
    fun `a rule is added and then given what it says`() {
        val added = EMPTY.changed(RuleList.Records, RuleChange.Add)
        val rule = added.rules.single()
        val addition = rule.then.additions(textRule = false).first { it.label == "Description" }
        val filled = added.changed(RuleList.Records, RuleChange.Replace(0, rule.copy(then = addition.add(rule.then))))
        assertEquals(
            "Description",
            filled.rules
                .single()
                .then
                .slots()
                .single()
                .label,
        )
    }

    @Test
    fun `rules move and are copied and removed in their order`() {
        val three = EMPTY.copy(rules = listOf(rule("a"), rule("b"), rule("c")))
        assertEquals(listOf("b", "a", "c"), three.changed(RuleList.Records, RuleChange.Move(0, 1)).names())
        assertEquals(listOf("a", "b", "c"), three.changed(RuleList.Records, RuleChange.Move(0, -1)).names())
        assertEquals(listOf("a", "b", "b", "c"), three.changed(RuleList.Records, RuleChange.Copy(1)).names())
        assertEquals(listOf("a", "c"), three.changed(RuleList.Records, RuleChange.Remove(1)).names())
    }

    @Test
    fun `only a rule of a text is offered what makes rows`() {
        val records = Then().additions(textRule = false).map { it.label }
        val text = Then().additions(textRule = true).map { it.label }
        assertTrue(records != text)
        assertTrue((records - text.toSet()).isNotEmpty())
    }

    @Test
    fun `every part that can be added has words`() {
        for (textRule in listOf(false, true)) {
            for (addition in Then().additions(textRule)) {
                val added = addition.add(Then())
                val words = added.slots().map { it.label }
                assertTrue(words.isNotEmpty() && words.all { it.isNotBlank() }, addition.label)
            }
        }
    }

    @Test
    fun `every kind of condition is written in one line`() {
        val value = Value.Text("{Name}")
        val said =
            listOf(
                Condition(value, isAny = listOf(Value.Text("A"), Value.Text("B"))),
                Condition(value, matches = "A.*"),
                Condition(value, blank = true),
                Condition(value, blank = true, not = true),
                Condition(value, sign = Sign.POSITIVE),
                Condition(value, sign = Sign.NEGATIVE, not = true),
            ).map { it.inWords() }
        assertEquals(
            listOf(
                "{Name} is A or B",
                "{Name} does fit A.*",
                "{Name} is blank",
                "{Name} is not blank",
                "{Name} is above zero",
                "{Name} is not below zero",
            ),
            said,
        )
        assertEquals("Always", rule("a").ifInWords())
    }

    @Test
    fun `every built in strategy is saved as it was opened`() {
        runBlocking {
            withTestLedger { ledger ->
                val pages = EditorPages(ledger, TEST_STAMP)
                for (strategy in builtInStrategies) {
                    val opened = pages.open(strategy.name)?.strategy
                    assertEquals(strategy, opened, strategy.name)
                    pages.save(strategy)
                    assertEquals(strategy, pages.open(strategy.name)?.strategy, strategy.name)
                }
            }
        }
    }
}
