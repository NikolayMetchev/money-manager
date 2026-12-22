package com.moneymanager.core.strategy

private fun koinlyName(column: String) = """{ "read": "{$column}", "cases": [{ "matches": "^([^;]+)", "gives": "$1" }] }"""

private fun koinlyAsset(column: String) =
    """{ "sharedIds": { "Koinly asset code": ${koinlyName(column)} }, "ids": { "Koinly asset id": { "read": "{$column}", "cases": [{ "matches": "^[^;]+;(.+)$", "gives": "$1" }] } } }"""

internal val KOINLY_CSV =
    """
    {
      "name": "Koinly", "comparison": "Koinly",
      "recognise": { "kind": "csv",
        "columns": ["ID (read-only)", "Date (UTC)", "Type", "Tag", "From Wallet (read-only)", "From Wallet ID", "From Amount", "From Currency",
                    "To Wallet (read-only)", "To Wallet ID", "To Amount", "To Currency", "Fee Amount", "Fee Currency", "Net Worth Amount",
                    "Net Worth Currency", "Fee Worth Amount", "Fee Worth Currency", "Net Value (read-only)", "Fee Value (read-only)",
                    "Value Currency (read-only)", "Deleted", "From Source (read-only)", "To Source (read-only)", "Negative Balances (read-only)",
                    "Missing Rates (read-only)", "Missing Cost Basis (read-only)", "Synced To Accounting At (UTC read-only)", "TxSrc", "TxDest", "TxHash", "Description"],
        "optional": ["Parent ID (read-only)", "Method Name (read-only)"] },
      "rules": [
        { "then": { "time": { "read": "{Date (UTC)}", "formats": ["yyyy-MM-dd HH:mm:ss","iso"] },
                     "description": ["{Description}", "{Method Name (read-only)}", "{Tag}", "{Type}"],
                     "identifiers": { "Koinly row": "{ID (read-only)}" },
                     "attributes": { "Type": "{Type}", "Tag": "{Tag}", "Blockchain transaction": "{TxHash}",
                                     "Parent ID": "{Parent ID (read-only)}", "Method": "{Method Name (read-only)}" }
        } },
        { "if": [{ "value": "{Deleted}", "is": ["true","TRUE","True"] }], "then": { "void": "Deleted in Koinly" } },
        { "if": [{ "value": "{From Amount}", "sign": "+" }], "then": { "lines": {
          "from": { "is": "own", "account": { "name": ${koinlyName("From Wallet (read-only)")}},
                    "asset": ${koinlyAsset("From Currency")}, "amount": "-{From Amount}" }
        } } },
        { "if": [{ "value": "{To Amount}", "sign": "+" }], "then": { "lines": {
          "to": { "is": "own", "account": { "name": ${koinlyName("To Wallet (read-only)")}},
                  "asset": ${koinlyAsset("To Currency")}, "amount": "{To Amount}" }
        } } },
        { "if": [{ "value": "{From Amount}", "sign": "+", "not": true }, { "value": "{To Amount}", "sign": "+" }],
          "then": { "lines": {
            "external": { "is": "claimed", "account": { "name": ["{Tag}", "External"] }, "asset": ${koinlyAsset("To Currency")},
                          "amount": "-{To Amount}" }
          } } },
        { "if": [{ "value": "{To Amount}", "sign": "+", "not": true }, { "value": "{From Amount}", "sign": "+" }],
          "then": { "lines": {
            "external": { "is": "claimed", "account": { "name": ["{Tag}", "External"] }, "asset": ${koinlyAsset("From Currency")},
                          "amount": "{From Amount}" }
          } } },
        { "if": [{ "value": "{From Amount}", "sign": "+" }, { "value": "{To Amount}", "sign": "+" },
                  { "value": "{From Currency}", "is": "{To Currency}", "not": true }], "then": { "lines": {
          "from": { "exchanged": true }, "to": { "exchanged": true }
        } } },
        { "if": [{ "value": "{From Amount}", "sign": "+" }, { "value": "{To Amount}", "sign": "+" },
                  { "value": "{From Currency}", "is": "{To Currency}" }], "then": { "lines": {
          "difference": { "is": "claimed", "account": { "name": "Transfer difference" }, "asset": ${koinlyAsset("From Currency")},
                          "amount": { "sum": ["{From Amount}", "-{To Amount}"] } }
        } } },
        { "if": [{ "value": "{Fee Amount}", "sign": "+" }], "then": { "lines": {
          "fee debit": { "is": "own", "account": { "name": [${koinlyName("From Wallet (read-only)")}, ${koinlyName("To Wallet (read-only)")} ] },
                         "asset": ${koinlyAsset("Fee Currency")}, "amount": "-{Fee Amount}" },
          "fee": { "is": "claimed", "account": { "name": "Fees" }, "asset": ${koinlyAsset("Fee Currency")}, "amount": "{Fee Amount}" }
        } } },
        { "if": [{ "value": "{From Amount}", "sign": "+", "not": true }, { "value": "{To Amount}", "sign": "+", "not": true }, { "value": "{Fee Amount}", "sign": "+", "not": true }],
          "then": { "skip": "Moves nothing" } }
      ]
    }
    """

private fun accointingAsset(
    column: String,
    name: String = "temporaryCurrencyName",
) = """{ "ids": { "Accointing asset code": { "read": "{$column}", "cases": [{ "matches": "^(?!\\?\\?\\?$)(.+)$", "gives": "$1" }] } },
        "name": { "read": "{$column}", "cases": [{ "matches": "^\\?\\?\\?$", "gives": "{$name}" }] } }"""

internal val ACCOINTING_EXCEL =
    """
    {
      "name": "Accointing", "comparison": "Accointing",
      "recognise": { "kind": "excel",
        "columns": ["timeExecuted","type","boughtQuantity","boughtCurrency","boughtCurrencyId","soldQuantity","soldCurrency","soldCurrencyId",
                    "feeQuantity","feeCurrency","feeCurrencyId","classification","walletName","walletProvider","txId","primaryAddress","otherAddress",
                    "temporaryCurrencyName","temporaryFeeCurrencyName","temporaryBoughtCurrencyTicker","temporarySoldCurrencyTicker",
                    "temporaryFeeCurrencyTicker","id","associatedTransferId","comments"], "optional": ["providerId"] },
      "rules": [
        { "then": { "time": { "read": "{timeExecuted}", "formats": ["d/M/yyyy HH:mm:ss","d/M/yyyy","iso"] },
                     "description": ["{comments}", "{classification}", "{type}"], "identifiers": { "Accointing row": "{id}" },
                     "attributes": { "Type": "{type}", "Classification": "{classification}", "Blockchain transaction": "{txId}",
                                      "Associated transfer": "{associatedTransferId}" } } },
        { "if": [{ "value": "{classification}", "is": "ignored" }], "then": { "void": "Ignored in Accointing" } },
        { "if": [{ "value": "{soldQuantity}", "sign": "+" }], "then": { "lines": {
            "sold": { "is": "own", "account": { "name": "{walletName}" }, "asset": ${accointingAsset("soldCurrency")}, "amount": "-{soldQuantity}" }
        } } },
        { "if": [{ "value": "{boughtQuantity}", "sign": "+" }], "then": { "lines": {
            "bought": { "is": "own", "account": { "name": "{walletName}" }, "asset": ${accointingAsset("boughtCurrency")}, "amount": "{boughtQuantity}" }
        } } },
        { "if": [{ "value": "{type}", "is": "deposit" }, { "value": "{boughtQuantity}", "sign": "+" }, { "value": "{associatedTransferId}", "blank": true }], "then": { "lines": {
            "external": { "is": "claimed", "account": { "name": ["{classification}", "External"] },
                          "asset": ${accointingAsset("boughtCurrency")}, "amount": "-{boughtQuantity}" }
        } } },
        { "if": [{ "value": "{type}", "is": "withdraw" }, { "value": "{soldQuantity}", "sign": "+" }, { "value": "{associatedTransferId}", "blank": true }], "then": { "lines": {
            "external": { "is": "claimed", "account": { "name": ["{classification}", "External"] },
                          "asset": ${accointingAsset("soldCurrency")}, "amount": "{soldQuantity}" }
        } } },
        { "if": [{ "value": "{type}", "is": "withdraw" }, { "value": "{associatedTransferId}", "blank": false }],
          "then": { "record": "transfer {id}", "lines": {
            "difference": { "is": "claimed", "account": { "name": "Transfer difference" }, "asset": ${accointingAsset("soldCurrency")} }
          } } },
        { "if": [{ "value": "{type}", "is": "deposit" }, { "value": "{associatedTransferId}", "blank": false }],
          "then": { "record": "transfer {associatedTransferId}" } },
        { "if": [{ "value": "{soldQuantity}", "sign": "+" }, { "value": "{boughtQuantity}", "sign": "+" },
                  { "value": "{soldCurrency}", "is": "{boughtCurrency}" }], "then": { "lines": {
            "difference": { "is": "claimed", "account": { "name": "Order difference" }, "asset": ${accointingAsset("soldCurrency")},
                            "amount": { "sum": ["{soldQuantity}", "-{boughtQuantity}"] } }
        } } },
        { "if": [{ "value": "{soldQuantity}", "sign": "+" }, { "value": "{boughtQuantity}", "sign": "+" },
                  { "value": "{soldCurrency}", "is": "{boughtCurrency}", "not": true }], "then": { "lines": {
            "sold": { "exchanged": true }, "bought": { "exchanged": true }
        } } },
        { "if": [{ "value": "{feeQuantity}", "sign": "+" }], "then": { "lines": {
            "fee debit": { "is": "own", "account": { "name": "{walletName}" }, "asset": ${accointingAsset(
        "feeCurrency",
        "temporaryFeeCurrencyName",
    )}, "amount": "-{feeQuantity}" },
            "fee": { "is": "claimed", "account": { "name": "Fees" }, "asset": ${accointingAsset("feeCurrency","temporaryFeeCurrencyName")}, "amount": "{feeQuantity}" }
        } } },
        { "if": [{ "value": "{soldQuantity}", "sign": "+", "not": true }, { "value": "{boughtQuantity}", "sign": "+", "not": true },
                  { "value": "{feeQuantity}", "sign": "+", "not": true }], "then": { "skip": "Moves nothing" } }
      ]
    }
    """
