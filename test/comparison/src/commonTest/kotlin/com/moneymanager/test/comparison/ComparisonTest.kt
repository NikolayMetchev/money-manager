@file:Suppress("UnusedSymbol", "HasPlatformType", "JUnitMalformedDeclaration") // Kotlin Multiplatform usages are outside the inspection module.

package com.moneymanager.test.comparison

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.test.reimportoracle.OracleCorpus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** That the comparison notices what it has to, with made-up balances. */
class ComparisonTest {
    private val scenario = OracleCorpus.MONZO_JOINT
    private val name = scenario.name
    private val old = balances("Tesco" to "12.40", "Monzo" to "-12.40")
    private val wrong = balances("Tesco" to "12.40", "Monzo" to "-10")
    private val difference = Difference(Holding("Monzo", "GBP"), old = "-12.4", new = "-10")

    @Test
    fun the_same_balances_are_no_problem_however_they_are_written() = check(new = balances("Monzo" to "-12.4", "Tesco" to "12.400"))

    @Test
    fun an_account_named_with_other_case_and_spacing_is_the_same_account() = check(new = balances("MONZO" to "-12.40", "tesco " to "12.40"))

    @Test
    fun an_account_that_holds_nothing_is_no_difference() =
        check(new = balances("Monzo" to "-12.40", "Tesco" to "12.40", "Payroll" to "5", "Payroll" to "-5"))

    @Test
    fun a_balance_that_differs_is_a_problem() = check(new = wrong, problems = arrayOf("$name: Monzo, GBP: was -12.4, is -10"))

    @Test
    fun an_account_that_is_missing_or_new_is_a_problem() =
        check(
            new = balances("Monzo" to "-12.40", "Unidentified" to "12.40"),
            problems = arrayOf("$name: Tesco, GBP: was 12.4, is 0", "$name: Unidentified, GBP: was 0, is 12.4"),
        )

    @Test
    fun an_intended_difference_is_no_problem() = check(new = wrong, intended = listOf(intended(difference)))

    @Test
    fun an_intended_difference_with_another_amount_is_a_problem() {
        val other = difference.copy(new = "-11")
        check(
            new = wrong,
            intended = listOf(intended(other)),
            problems = arrayOf("$name: $difference", "$name: no longer differs like this, so take it off INTENDED: $other"),
        )
    }

    @Test
    fun a_scenario_that_v2_cannot_read_has_to_be_listed() {
        check(new = null, notYet = mapOf(name to "S13"))
        check(new = null, problems = arrayOf("$name: v2 can't read it, and NOT_YET doesn't say what is missing"))
    }

    @Test
    fun a_scenario_that_v2_can_read_by_now_has_to_come_off_the_list() =
        check(new = old, notYet = mapOf(name to "S13"), problems = arrayOf("$name: v2 can read it now, so take it off NOT_YET"))

    @Test
    fun a_scenario_that_does_not_exist_is_a_problem() =
        check(new = old, notYet = mapOf("Gone" to "S13"), problems = arrayOf("Gone: there is no such scenario"))

    private fun check(
        new: Balances?,
        notYet: Map<String, String> = emptyMap(),
        intended: List<IntendedDifference> = emptyList(),
        vararg problems: String,
    ) = runTest {
        assertEquals(problems.toList(), Comparison({ old }, { new }, notYet, intended).problems(listOf(scenario)))
    }

    private fun intended(difference: Difference) = IntendedDifference(name, difference, reason = "Made up")

    private fun balances(vararg amounts: Pair<String, String>) =
        Balances(amounts.map { [account, amount] -> Holding(account, "GBP") to BigDecimal(amount) })
}
