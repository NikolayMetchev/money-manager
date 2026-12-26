package com.moneymanager.screens.terminal

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlin.test.Test
import kotlin.test.assertContains

class HistoryPlaceTest {
    private val seed: suspend (MoneyManagerDatabase) -> Unit = {
        it.addStatement(listOf(Paid("2026-05-02", "Weekly shop", "Current", "Shop", "10")))
    }

    @Test
    fun aChangeOpensInPlaceOfTheListAndUndoingShowsWhatItWillDoFirst() =
        withLedger(seed) { ledgers ->
            terminal(ledgers) { _, _ ->
                screen(::databaseOpen)

                press("4")
                screen { it.contains("statement.csv was added") }
                press("Enter")
                val change = screen { it.contains("u Undo") }
                assertContains(change, "1 new payment")

                press("u")
                screen { it.contains("What undoing it will do") }
                press("Escape")
                screen { it.contains("u Undo") }
            }
        }

    @Test
    fun aPaymentOfAChangeLeadsToItWithThatEntryShown() =
        withLedger(seed) { ledgers ->
            terminal(ledgers) { _, _ ->
                screen(::databaseOpen)

                press("4")
                screen { it.contains("statement.csv was added") }
                press("Enter")
                screen { it.contains("Weekly shop") }
                press("Enter")

                screen { it.contains("History") && it.contains("statement.csv was added") }
            }
        }
}
