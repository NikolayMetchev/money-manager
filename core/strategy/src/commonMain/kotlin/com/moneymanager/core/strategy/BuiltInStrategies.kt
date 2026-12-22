package com.moneymanager.core.strategy

/** The strategies the app knows before a catalogue is installed: each written in the format a person writes one in. */
val builtInStrategies: List<Strategy> by lazy {
    listOf(
        MONZO_CSV,
        MONZO_API,
        MARCUS_CSV,
        STARLING_API,
        WISE_CSV,
        WISE_STATEMENT_CSV,
        WISE_API,
        REVOLUT_CSV,
        PAYPAL_CSV,
        PAYPAL_API,
        CURVE_CSV,
        CURVE_HISTORY_CSV,
        FREETRADE_CSV,
        CELSIUS_CSV,
        CRYPTO_COM_CARD_CSV,
        CRYPTO_COM_CARD_EXCEL,
        CRYPTO_COM_CASH_CSV,
        CRYPTO_COM_CRYPTO_CSV,
        CRYPTO_COM_EXCHANGE_API,
        BINANCE_CSV,
        BINANCE_API,
        BYBIT_SPOT_CSV,
        BYBIT_FUNDING_CSV,
        BYBIT_UNIFIED_CSV,
        BYBIT_API,
        KRAKEN_API,
        COINBASE_API,
        REVOLUT_X_API,
        UK_PAYSLIP_PDF,
        UK_P60_PDF,
        KOINLY_CSV,
        ACCOINTING_EXCEL,
        GNUCASH_SQLITE,
        MONEY_MANAGER_SQLITE,
        SANTANDER_QIF,
        AMERICAN_EXPRESS_QIF,
        AMERICAN_EXPRESS_PDF,
        BARCLAYCARD_CSV,
        BARCLAYCARD_OFX,
    ).map {
        StrategyJson.read(it)
    }
}

/**
 * Marcus by Goldman Sachs savings exports: one signed GBP row per movement, dated without a time. Marcus names both ends only by
 * account number, without a sort code: its own in `AccountNumber`, the other in the description ("Transfer from 40005678"). So a
 * transfer a bank feed records, naming the accounts by sort code and number, lands on the same two accounts. The export has no
 * transaction id, but its running balance makes each row unique, and overlapping exports repeat a row exactly, so the account,
 * date, amount and balance identify a row.
 */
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
            "description": "{Description}",
            "identifiers": { "Marcus row": "{AccountNumber} {TransactionDate} {Value} {AccountBalance}" },
            "lines": {
              "own": {
                "is": "own",
                "account": { "name": "Marcus", "bank": { "country": "GB", "number": "{AccountNumber}" } },
                "asset": { "currency": "GBP" },
                "amount": "{Value}"
              },
              "balance": {
                "is": "balance",
                "account": { "name": "Marcus", "bank": { "country": "GB", "number": "{AccountNumber}" } },
                "asset": { "currency": "GBP" },
                "amount": "{AccountBalance}"
              }
            }
          }
        },
        {
          "name": "A transfer to or from another account",
          "if": [{ "value": "{Description}", "matches": "^(?:Transfer from|Withdrawal to)\\s+\\d+$" }],
          "then": {
            "lines": {
              "other": {
                "is": "claimed",
                "account": {
                  "name": { "read": "{Description}", "cases": [{ "matches": "(\\d+)$", "gives": "Account $1" }] },
                  "bank": { "country": "GB", "number": { "read": "{Description}", "cases": [{ "matches": "(\\d+)$", "gives": "$1" }] } }
                }
              }
            }
          }
        },
        {
          "name": "Interest",
          "if": [{ "value": "{Description}", "matches": "^Interest\\b" }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Marcus Interest" } } } }
        },
        {
          "name": "Anything else",
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "{Description}" } } } }
        }
      ]
    }
    """.trimIndent()
