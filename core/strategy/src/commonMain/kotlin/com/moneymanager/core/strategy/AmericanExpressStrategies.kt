package com.moneymanager.core.strategy

/**
 * American Express's QIF statements end every record's memo with "Process Date dd/mm/yyyy", after a merchant type such as
 * "RETAIL GOODS", which is how they are told from another bank's. The payee is the merchant, and the check number is Amex's own
 * reference. It is kept, not used to tell purchases apart: a PDF statement of the same purchases has none, and the QIF and
 * the PDF of one month have to pair. A payment into the card ("PAYMENT RECEIVED - THANK YOU")
 * doesn't say who paid, so its claim names no account: the engine finds the bank's record of it.
 */
internal const val AMERICAN_EXPRESS_QIF =
    """
    {
      "name": "American Express QIF",
      "institution": "American Express",
      "recognise": {
        "kind": "qif",
        "columns": ["Date", "Amount", "Payee", "Memo", "Category", "Transfer Account", "Check Number", "Cleared", "Account"],
        "if": [{ "value": "{Memo}", "matches": "\\bProcess Date \\d{2}/\\d{2}/\\d{4}\\s*$" }]
      },
      "rules": [
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Amount}", "sign": "+", "not": true }, { "value": "{Amount}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "name": "Everything",
          "then": {
            "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"], "zone": "UTC" },
            "description": "{Payee}",
            "attributes": {
              "Reference": "{Check Number}",
              "Process date": { "read": "{Memo}", "cases": [{ "matches": "\\bProcess Date (\\d{2}/\\d{2}/\\d{4})\\s*$", "gives": "$1" }] },
              "Merchant type": { "read": "{Memo}", "cases": [{ "matches": "^\\s*(\\S.*?)\\s+Process Date\\b", "gives": "$1" }] }
            },
            "lines": {
              "own": { "is": "own", "account": { "name": "American Express" }, "asset": { "currency": "GBP" }, "amount": "{Amount}" },
              "other": { "is": "claimed" }
            }
          }
        },
        {
          "name": "A merchant",
          "if": [{ "value": "{Payee}", "matches": "^(?:PAYMENT|DIRECT DEBIT) RECEIVED\\b", "not": true }],
          "then": { "lines": { "other": { "account": { "name": "{Payee}" } } } }
        }
      ]
    }
    """

/**
 * American Express's monthly PDF statements, in every layout since 2008. The text rules read the statement date from the page
 * header (`xxxx-xxxxxx-01234   19/01/13`) and start a row at each transaction: one date in the 2008 layout
 * (`February 28  MERCHANT  29.29`), the transaction's and the process date since (`Jan 2  Jan 3  MERCHANT  ref  53.98  42.87`,
 * the last amount in sterling). The lines below add to it: `CR`, alone or after the currency's name, is a credit, and a foreign
 * spend has its exchange rate and fee. A section's `Total …` line ends the row above it, as a total can be a credit too.
 *
 * Rows carry no year, so it is the statement's, or the year before for a date after the statement's. Payments into the card,
 * and a credit balance paid back, don't say which bank: their claims name no account, and the engine finds the bank's record.
 */
internal const val AMERICAN_EXPRESS_PDF =
    """
    {
      "name": "American Express PDF",
      "institution": "American Express",
      "recognise": { "kind": "pdf", "columns": ["statementDate", "website"] },
      "text": [
        {
          "name": "Website",
          "then": { "capture": "\\b(?<website>americanexpress\\.co\\.uk)\\b", "row": "every" }
        },
        {
          "name": "Statement date",
          "then": { "capture": "xxxx-xxxxxx-\\d+\\s+(?<statementDate>\\d{2}/\\d{2}/\\d{2})\\b", "row": "every" }
        },
        {
          "name": "Transaction",
          "then": {
            "capture": "^(?<month>Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]* +(?<day>\\d{1,2})(?: +(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]* +\\d{1,2} +| {2,})(?<description>.+?) {2,}(?:(?<foreignAmount>[\\d,]+\\.\\d\\d) +)?(?<amount>[\\d,]+\\.\\d\\d)$",
            "row": "new",
            "set": { "date": "{day} {month}" }
          }
        },
        { "name": "Credit", "then": { "capture": "^(?:.*\\s)?(?<credit>CR)$", "row": "same" } },
        { "name": "Exchange rate", "then": { "capture": "\\bExchange Rate (?<exchangeRate>\\d*\\.\\d+)", "row": "same" } },
        { "name": "Foreign fee", "then": { "capture": "\\bNonsterling Transaction Fee (?<foreignFee>\\d*\\.\\d+)", "row": "same" } },
        { "name": "Section total", "then": { "capture": "^Total\\b", "row": "new" } }
      ],
      "rules": [
        {
          "name": "A section's total",
          "if": [{ "value": "{date}", "blank": true }],
          "then": { "skip": "A section's total, not a transaction" }
        },
        {
          "name": "Nothing moved",
          "if": [{ "value": "{amount}", "sign": "+", "not": true }, { "value": "{amount}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "name": "A credit",
          "if": [{ "value": "{credit}", "blank": false }],
          "then": { "lines": { "own": { "is": "own", "amount": "{amount}" } } }
        },
        {
          "name": "Everything",
          "then": {
            "time": {
              "read": "{date}",
              "formats": ["d MMM"],
              "zone": "UTC",
              "yearFrom": { "read": "{statementDate}", "formats": ["dd/MM/yy"] }
            },
            "description": "{description}",
            "attributes": {
              "Foreign amount": "{foreignAmount}",
              "Exchange rate": "{exchangeRate}",
              "Foreign fee": "{foreignFee}"
            },
            "lines": {
              "own": { "is": "own", "account": { "name": "American Express" }, "asset": { "currency": "GBP" }, "amount": "-{amount}" },
              "other": { "is": "claimed" }
            }
          }
        },
        {
          "name": "A merchant",
          "if": [{ "value": "{description}", "matches": "^(?:(?:PAYMENT|DIRECT DEBIT) RECEIVED|CREDIT BALANCE REFUNDED)\\b", "not": true }],
          "then": { "lines": { "other": { "account": { "name": "{description}" } } } }
        }
      ]
    }
    """
