package com.moneymanager.screens.terminal

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

private const val DAYS = 250

// More than the parts there are to read.
private const val PRESSES = 20

private val FIRST = LocalDate(2024, 1, 1)

class TransactionsPlaceTest {
    @Test
    fun browsesAnAccountFromTheAccountsPlaceWithPagingRangesJumpsAndDetail() =
        withLedger(
            { database ->
                database.addStatement(
                    (0 until DAYS).map { day ->
                        Paid(FIRST.plus(DatePeriod(days = day)).toString(), "Groceries ${day + 1}.", "Current", "Shop", "1")
                    },
                )
                database.addOwner("Alex", "Current")
            },
        ) { ledgers ->
            terminal(ledgers) { _, _ ->
                screen { it.contains("Current") }

                // Enter on an account opens its page, newest first.
                press("Enter")
                val newest = screen { it.contains("Groceries $DAYS.") }
                assertContains(newest, "−1 GBP")

                // Going to the end reads older payments, part by part, until the oldest is there.
                repeat(PRESSES) {
                    if (!screen().contains("Groceries 1.")) press("End")
                }
                screen { it.contains("Groceries 1.") }

                // A range keeps only its days, both ends included.
                press("f")
                screen { it.contains("From (YYYY-MM-DD") }
                type("2024-01-10")
                press("Enter")
                screen { it.contains("from 2024-01-10") }
                press("t")
                screen { it.contains("To (YYYY-MM-DD") }
                type("2024-01-12")
                press("Enter")
                val ranged = screen { it.contains("to 2024-01-12") && it.contains("Groceries 12.") }
                assertContains(ranged, "Groceries 10.")
                assertFalse(ranged.contains("Groceries 13."))
                press("x")
                screen { it.contains("Groceries $DAYS.") }

                // A jump lands on the day, with the newer payments still a key away.
                press("j")
                screen { it.contains("Jump to (YYYY-MM-DD") }
                type("2024-01-20")
                press("Enter")
                val jumped = screen { it.contains("Groceries 20.") && !it.contains("Groceries $DAYS.") }
                assertContains(jumped, "Groceries 19.")

                // The chosen payment opens with where each figure came from.
                press("Enter")
                val detail = screen { it.contains("According to") }
                assertContains(detail, "Groceries 20.")
                assertContains(detail, "History")

                // An amount leads to its account, at this payment.
                press("ArrowDown")
                press("ArrowDown")
                press("o")
                screen { it.contains("Groceries 20.") && it.contains("Groceries 19.") && !it.contains("According to") }
                press("Escape")
                screen { it.contains("According to") }
                press("Escape")
                screen { it.contains("Groceries 19.") }
            }
        }
}
