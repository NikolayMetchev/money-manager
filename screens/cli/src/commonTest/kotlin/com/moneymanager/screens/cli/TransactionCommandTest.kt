package com.moneymanager.screens.cli

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class TransactionCommandTest {
    private suspend fun Fixture.milk(): String =
        mm("transactions")
            .data<List<TransactionJson>>()
            .single { it.description == "Milk" }
            .id
            .toString()

    @Test
    fun transactionGolden() = withFixture { assertEquals(TRANSACTION_GOLDEN, json("transaction", milk())) }

    @Test
    fun theTextSaysWhoSaysSoInPlainWords() =
        withFixture {
            val run = mm("transaction", milk(), interactive = true)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertContains(run.stdout, "Current: -25.5 GBP")
            assertContains(run.stdout, "Because, according to Bank (statement.csv): Milk")
            assertContains(run.stdout, "Bank says, 2024-03-02 (statement.csv): Milk")
            listOf("leg", "record", "claim").forEach { assertFalse(run.stdout.contains(it, ignoreCase = true), it) }
        }
}
