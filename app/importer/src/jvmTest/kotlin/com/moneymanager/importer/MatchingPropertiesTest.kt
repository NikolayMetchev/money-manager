package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.Standing
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.match
import kotlin.test.Test
import kotlin.test.assertEquals

class MatchingPropertiesTest {
    @Test
    fun `reciprocal statements conserve balances for a thousand generated transfers in either order`() {
        for (pence in 1..1_000) {
            val amount = BigDecimal(pence).movePointLeft(2)
            val debit = record("bank", "Current", "Savings", -amount)
            val credit = record("savings", "Savings", "Current", amount)
            for (input in listOf(listOf(debit, credit), listOf(credit, debit))) {
                val legs = checkTransactions(match(input).map(::conclude)).single().movements
                assertEquals(2, legs.size)
                assertEquals(0, legs.single { it.account == "Current" }.amount.compareTo(-amount))
                assertEquals(0, legs.single { it.account == "Savings" }.amount.compareTo(amount))
            }
        }
    }

    private fun record(
        source: String,
        own: String,
        claim: String,
        amount: BigDecimal,
    ): Record =
        Record(
            SourceKey(source),
            "2026-12-01",
            "Transfer",
            listOf(
                Line(Standing.Own, Movement(own, "GBP", amount)),
                Line(Standing.Claimed, Movement(claim, "GBP", -amount)),
            ),
        )
}
