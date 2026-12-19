package com.moneymanager.core.strategy

import com.moneymanager.core.model.LineAccount
import kotlin.test.Test
import kotlin.test.assertEquals

/** The example in the design (docs/v2/design/import-engine/strategies.md), as it is written there. */
class DesignExampleTest {
    private val strategy =
        StrategyJson.read(
            """
            {
              "name": "Example Bank CSV",
              "recognise": {
                "kind": "csv",
                "columns": ["Date", "Type", "Name", "Amount", "Balance", "Reference"]
              },
              "rules": [
                {
                  "name": "Not settled yet",
                  "if": [{ "value": "{Type}", "is": "PENDING" }],
                  "then": { "skip": "The next export has it settled" }
                },
                {
                  "name": "The bank's own charges",
                  "if": [{ "value": "{Type}", "is": ["FEE", "CHARGE"] }],
                  "then": { "lines": { "other": { "is": "fee", "feeOf": "own" } } }
                },
                {
                  "name": "Everything",
                  "then": {
                    "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"], "zone": "Europe/London" },
                    "description": ["{Reference}", "{Name}", "{Type}"],
                    "attributes": { "Type": "{Type}" },
                    "lines": {
                      "own": {
                        "is": "own",
                        "account": { "name": "Example Bank" },
                        "asset": { "currency": "GBP" },
                        "amount": "{Amount}"
                      },
                      "other": { "is": "claimed", "account": { "name": "{Name}" } },
                      "balance": { "is": "balance", "account": { "name": "Example Bank" }, "amount": "{Balance}" }
                    }
                  }
                }
              ]
            }
            """,
        )

    @Test
    fun `the design example skips a pending row and reads a payment and a charge`() {
        val output =
            strategy.readRows(
                listOf("02/01/2026", "PENDING", "Shop", "-1.00", "99.00", ""),
                listOf("02/01/2026", "CARD", "Shop", "-5.00", "95.00", "Coffee"),
                listOf("03/01/2026", "FEE", "Example Bank", "-1.00", "94.00", ""),
            )
        assertEquals(1, output.skipped.size)
        assertEquals(emptyList(), output.unread)
        val [payment, charge] = output.records
        assertEquals("Coffee", payment.description)
        assertEquals(listOf("Example Bank" to "-5", "Shop" to "5", "Example Bank" to "95"), payment.amounts())
        assertEquals(LineAccount.FeeOf(0), charge.lines[1].account)
    }
}
