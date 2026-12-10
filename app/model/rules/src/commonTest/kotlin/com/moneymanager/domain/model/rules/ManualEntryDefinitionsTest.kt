package com.moneymanager.domain.model.rules

import kotlin.test.Test
import kotlin.test.assertEquals

class ManualEntryDefinitionsTest {
    private val interest = RuleAction.ManualEntry("Interest earned", "Interest earned", "interest", counterparty = "Wise Interest")
    private val fee = RuleAction.ManualEntry("Withdrawal fee", "Withdrawal fee", "fee", excludedFromBalances = true)

    private fun rule(vararg actions: RuleAction) = StrategyRule(actions = actions.toList())

    @Test
    fun `identical actions in one strategy or several are one definition`() {
        val definitions =
            manualEntryDefinitions(
                listOf(
                    "Wise CSV" to listOf(rule(interest), rule(interest)),
                    "Binance CSV" to listOf(rule(fee)),
                    "Wise Statement CSV" to listOf(rule(RuleAction.Skip, interest)),
                ),
            )

        assertEquals(
            listOf(
                ManualEntryDefinition.Agreed(interest.key, listOf("Wise CSV", "Wise Statement CSV"), interest),
                ManualEntryDefinition.Agreed(fee.key, listOf("Binance CSV"), fee),
            ),
            definitions,
        )
    }

    @Test
    fun `actions under one name that differ conflict whichever strategy holds them`() {
        val elsewhere = interest.copy(counterparty = "TransferWise")
        val reworded = interest.copy(description = "Interest")

        assertEquals(
            listOf(ManualEntryDefinition.Conflicting(interest.key, listOf("Wise CSV"), listOf(interest, elsewhere))),
            manualEntryDefinitions(listOf("Wise CSV" to listOf(rule(interest), rule(elsewhere)))),
        )
        assertEquals(
            listOf(ManualEntryDefinition.Conflicting(interest.key, listOf("Wise CSV", "Other CSV"), listOf(interest, reworded))),
            manualEntryDefinitions(listOf("Wise CSV" to listOf(rule(interest)), "Other CSV" to listOf(rule(reworded)))),
        )
    }

    @Test
    fun `the same name under another relationship type is another key`() {
        val asFee = interest.copy(relationshipType = "fee")

        assertEquals(
            listOf(
                ManualEntryDefinition.Agreed(interest.key, listOf("Wise CSV"), interest),
                ManualEntryDefinition.Agreed(asFee.key, listOf("Wise CSV"), asFee),
            ),
            manualEntryDefinitions(listOf("Wise CSV" to listOf(rule(interest, asFee)))),
        )
    }
}
