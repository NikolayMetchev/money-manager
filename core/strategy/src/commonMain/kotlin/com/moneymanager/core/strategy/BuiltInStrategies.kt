package com.moneymanager.core.strategy

/** The strategies the app knows before a catalogue is installed: each written in the format a person writes one in. */
val builtInStrategies: List<Strategy> by lazy {
    listOf(MONZO_CSV, MARCUS_CSV, SANTANDER_QIF, AMERICAN_EXPRESS_QIF, AMERICAN_EXPRESS_PDF, BARCLAYCARD_CSV, BARCLAYCARD_OFX).map {
        StrategyJson.read(it)
    }
}

private const val MONZO_CSV =
    """
    {
      "name": "Monzo CSV",
      "institution": "Monzo",
      "recognise": {
        "kind": "csv",
        "columns": ["Transaction ID", "Date", "Time", "Type", "Name", "Amount", "Currency", "Local currency", "Description"],
        "optional": [
          "Emoji", "Category", "Local amount", "Notes and #tags", "Address", "Receipt", "Category split", "Money Out", "Money In"
        ]
      },
      "rules": [
        {
          "then": {
            "time": { "read": "{Date} {Time}", "formats": ["dd/MM/yyyy HH:mm:ss"], "zone": "UTC" },
            "description": "{Description}",
            "attributes": {
              "Bank's category": "{Category}",
              "Notes and tags": "{Notes and #tags}",
              "Merchant address": "{Address}",
              "Receipt": "{Receipt}",
              "Transaction type": "{Type}"
            }
          }
        },
        {
          "name": "A payment in its own currency",
          "if": [
            { "value": "{Type}", "is": "Faster payment" },
            { "value": "{Currency}", "is": "{Local currency}" }
          ],
          "then": {
            "lines": {
              "own": { "is": "own", "account": "chosen", "asset": { "currency": "{Currency}" }, "amount": "{Amount}" },
              "other": { "is": "claimed", "account": { "name": "{Name}" } }
            }
          }
        }
      ]
    }
    """.trimIndent()

private const val MARCUS_CSV =
    """
    {
      "name": "Marcus CSV",
      "institution": "Marcus",
      "recognise": {
        "kind": "csv",
        "columns": ["TransactionDate", "Description", "Value", "AccountBalance", "AccountName", "AccountNumber"]
      },
      "rules": [
        {
          "then": {
            "time": { "read": "{TransactionDate}", "formats": ["yyyyMMdd"] },
            "description": "{Description}"
          }
        },
        {
          "name": "A transfer to or from another account",
          "if": [{ "value": "{Description}", "matches": "^(?:Transfer from|Withdrawal to)\\s+\\d+$" }],
          "then": {
            "lines": {
              "own": { "is": "own", "account": { "name": "Marcus" }, "asset": { "currency": "GBP" }, "amount": "{Value}" },
              "other": {
                "is": "claimed",
                "account": {
                  "name": { "read": "{Description}", "cases": [{ "matches": "(\\d+)$", "gives": "Account $1" }] }
                }
              }
            }
          }
        }
      ]
    }
    """.trimIndent()
