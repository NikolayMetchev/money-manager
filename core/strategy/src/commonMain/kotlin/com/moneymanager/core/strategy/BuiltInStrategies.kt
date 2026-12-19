package com.moneymanager.core.strategy

/** The strategies the app knows before a catalogue is installed: each written in the format a person writes one in. */
val builtInStrategies: List<Strategy> by lazy {
    listOf(MONZO_CSV, MONZO_API, MARCUS_CSV, SANTANDER_QIF, AMERICAN_EXPRESS_QIF, AMERICAN_EXPRESS_PDF, BARCLAYCARD_CSV, BARCLAYCARD_OFX)
        .map {
            StrategyJson.read(it)
        }
}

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
