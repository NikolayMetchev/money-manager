package com.moneymanager.core.strategy

internal const val BARCLAYCARD_CSV =
    """
    {
      "name": "Barclaycard CSV",
      "institution": "Barclaycard",
      "recognise": { "kind": "csv", "columns": ["Date", "Account/Card No", "Amount", "Subcategory", "Memo"] },
      "rules": [
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Amount}", "sign": "+", "not": true }, { "value": "{Amount}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "name": "Merchant label",
          "then": {
            "set": { "merchant": { "read": "{Memo}", "cases": [{ "matches": "^\\s*(\\S.*?)(?:\\t| {2,}|$)", "gives": "$1" }] } }
          }
        },
        {
          "name": "Merchant purchase or refund",
          "if": [{ "value": "{Subcategory}", "is": "Payment received", "not": true }],
          "then": { "lines": { "other": { "account": { "name": "{merchant}" } } } }
        },
        {
          "then": {
            "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"] },
            "description": "{merchant}",
            "attributes": {
              "barclaycard-card-number": "{Account/Card No}",
              "barclaycard-subcategory": "{Subcategory}",
              "barclaycard-memo": "{Memo}"
            },
            "lines": {
              "own": { "is": "own", "account": { "name": "Barclaycard" }, "asset": { "currency": "GBP" }, "amount": "-{Amount}" },
              "other": { "is": "claimed" }
            }
          }
        }
      ]
    }
    """

internal const val BARCLAYCARD_OFX =
    """
    {
      "name": "Barclaycard (OFX)",
      "institution": "Barclaycard",
      "recognise": {
        "kind": "ofx",
        "columns": ["Date", "Time", "UTC Offset", "User Date", "Amount", "Type", "FITID", "Reference", "Check Number", "Name", "Memo",
                    "Currency", "Original Currency", "Exchange Rate", "Account ID", "Bank ID", "Account Type", "Institution"],
        "if": [{ "value": "{FITID}", "matches": "^\\d{17}$" }]
      },
      "rules": [
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Amount}", "sign": "+", "not": true }, { "value": "{Amount}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "name": "Foreign amount and fee",
          "then": {
            "set": {
              "foreign": { "read": "{Memo}", "cases": [{ "matches": "^\\d+/([\\d.,]+) ", "gives": "$1" }] },
              "currency": { "read": "{Memo}", "cases": [
                { "matches": "(?i)^\\d+/[\\d.,]+ EURO\\b", "gives": "EUR" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:U\\.?S\\.?|UNITED STATES) DOLLAR\\b", "gives": "USD" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:UK POUND|POUND STERLING)\\b", "gives": "GBP" },
                { "matches": "(?i)^\\d+/[\\d.,]+ CANADIAN DOLLAR\\b", "gives": "CAD" },
                { "matches": "(?i)^\\d+/[\\d.,]+ AUSTRALIAN DOLLAR\\b", "gives": "AUD" },
                { "matches": "(?i)^\\d+/[\\d.,]+ NEW ZEALAND DOLLAR\\b", "gives": "NZD" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:JAPANESE YEN|YEN)\\b", "gives": "JPY" },
                { "matches": "(?i)^\\d+/[\\d.,]+ SWISS FRANC\\b", "gives": "CHF" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:BULGARIAN LEV|LEV)\\b", "gives": "BGN" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:POLISH ZLOTY|ZLOTY)\\b", "gives": "PLN" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:CZECH KORUNA|KORUNA)\\b", "gives": "CZK" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:SOUTH AFRICAN RAND|RAND)\\b", "gives": "ZAR" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:HONG KONG DOLLAR|HK DOLLAR)\\b", "gives": "HKD" },
                { "matches": "(?i)^\\d+/[\\d.,]+ SINGAPORE DOLLAR\\b", "gives": "SGD" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:THAI BAHT|BAHT)\\b", "gives": "THB" },
                { "matches": "(?i)^\\d+/[\\d.,]+ (?:INDIAN RUPEE|RUPEE)\\b", "gives": "INR" }
              ] },
              "fee": { "read": "{Memo}", "cases": [{ "matches": "Transaction Fee £([\\d.,]+)", "gives": "$1" }] }
            }
          }
        },
        {
          "name": "Foreign fee included in the card amount",
          "if": [{ "value": "{fee}", "blank": false }, { "value": "{currency}", "blank": false }],
          "then": {
            "lines": {
              "fee": { "is": "fee", "feeOf": "own", "asset": { "currency": "{Currency}" }, "amount": "{fee}" }
            }
          }
        },
        {
          "name": "Foreign refund",
          "if": [{ "value": "{foreign}", "blank": false }, { "value": "{currency}", "blank": false }, { "value": "{currency}", "is": "{Currency}", "not": true }, { "value": "{Amount}", "sign": "+" }],
          "then": { "lines": { "other": { "amount": "-{foreign}" } } }
        },
        {
          "name": "Foreign purchase or refund",
          "if": [{ "value": "{foreign}", "blank": false }, { "value": "{currency}", "blank": false }, { "value": "{currency}", "is": "{Currency}", "not": true }],
          "then": {
            "lines": {
              "own": { "exchanged": true },
              "other": { "asset": { "currency": "{currency}" }, "exchanged": true, "amount": "{foreign}" }
            }
          }
        },
        {
          "name": "Merchant purchase or refund",
          "if": [{ "value": "{Name}", "matches": "(?i)^payment\\b", "not": true }],
          "then": { "lines": { "other": { "account": { "name": "{Name}" } } } }
        },
        {
          "then": {
            "time": { "read": "{Date}", "formats": ["yyyy-MM-dd"] },
            "description": "{Name}",
            "identifiers": { "barclaycard-fitid": "{FITID}" },
            "attributes": { "Foreign amount": "{foreign}", "Foreign fee": "{fee}", "Memo": "{Memo}" },
            "lines": {
              "own": { "is": "own", "account": { "name": "Barclaycard" }, "asset": { "currency": "{Currency}" }, "amount": "{Amount}" },
              "other": { "is": "claimed" }
            }
          }
        }
      ]
    }
    """
