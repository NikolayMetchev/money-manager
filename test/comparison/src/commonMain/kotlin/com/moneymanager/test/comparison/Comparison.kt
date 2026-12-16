package com.moneymanager.test.comparison

import com.moneymanager.test.reimportoracle.OracleScenario

/**
 * A balance that v2 gives differently on purpose, with the [reason]. The amounts are part of it, so that a second change to
 * the same balance doesn't go unnoticed.
 */
data class IntendedDifference(
    val scenario: String,
    val difference: Difference,
    val reason: String,
)

/**
 * Gives every scenario to both apps and says what is wrong. [notYet] names the scenarios that v2 can't read yet, each with the
 * items of the plan (docs/v2/plan) that will change that. [intended] lists the differences that are right.
 *
 * Both lists have to be exact: a scenario that can be read by now, or a difference that is gone, is wrong too. So neither can
 * hide something that it wasn't written for.
 */
class Comparison(
    private val oldBalances: suspend (OracleScenario) -> Balances,
    private val newApp: NewApp,
    private val notYet: Map<String, String>,
    private val intended: List<IntendedDifference>,
) {
    suspend fun problems(scenarios: List<OracleScenario>): List<String> {
        val names = scenarios.map { it.name }.toSet()
        val unknown = (notYet.keys + intended.map { it.scenario } - names).map { "$it: there is no such scenario" }
        return unknown + scenarios.flatMap { problems(it) }
    }

    private suspend fun problems(scenario: OracleScenario): List<String> {
        val name = scenario.name
        val new = newApp.balances(scenario.gift())
        if (new == null) {
            return if (name in notYet) emptyList() else listOf("$name: v2 can't read it, and NOT_YET doesn't say what is missing")
        }
        val found = differences(oldBalances(scenario), new)
        val expected = intended.filter { it.scenario == name }.map { it.difference }
        return listOfNotNull("$name: v2 can read it now, so take it off NOT_YET".takeIf { name in notYet }) +
            (found - expected.toSet()).map { "$name: $it" } +
            (expected - found.toSet()).map { "$name: no longer differs like this, so take it off INTENDED: $it" }
    }
}
