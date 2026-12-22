package com.moneymanager.core.strategy

/**
 * Santander's QIF statements put the whole of a transaction's text in the payee: "DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS
 * REF …, MANDATE NO 0013, 1352.23". The patterns were tuned against a full statement history; ".*?\bTO" skips the "VIA FASTER
 * PAYMENT" and "REF.<x>" that vary from row to row. A pended payment to someone is theirs, and any other pended text is a fee
 * of the account.
 *
 * The old app matched every pattern ignoring case, so each pattern here does too: `(?i)`.
 */
internal const val SANTANDER_QIF =
    """
    {
      "name": "Santander QIF",
      "institution": "Santander",
      "recognise": {
        "kind": "qif",
        "columns": ["Date", "Amount", "Payee", "Memo", "Category", "Transfer Account", "Check Number", "Cleared", "Account"],
        "if": [
          {
            "value": "{Payee}",
            "matches": "(?i)^(CARD PAYMENT|DIRECT DEBIT|\\d+ DIRECT DEBIT|FASTER PAYMENTS RECEIPT|PAYM\\b|BILL PAYMENT|STANDING ORDER|Third party payment|CASH |CHEQUE|BANK GIRO CREDIT|MONTHLY ACCOUNT FEE|INTEREST|MAINTAINING THE ACCOUNT|CREDIT FROM|TRANSFER)"
          }
        ]
      },
      "rules": [
        {
          "name": "Everything",
          "then": {
            "set": {
              "person": {
                "read": "{Payee}",
                "cases": [
                  { "matches": "(?i)^FASTER PAYMENTS RECEIPT\\b.*?\\bFROM\\s+([^,]+?)\\s*,", "gives": "$1" },
                  { "matches": "(?i)^PAYM\\b.*?\\bFROM\\s+([^,]+?)\\s*(?:,|\\s+REFERENCE\\b)", "gives": "$1" },
                  { "matches": "(?i)^PAYM\\b.*?\\bTO\\s+(.+?)(?:\\s+REFERENCE\\b|,)", "gives": "$1" },
                  { "matches": "(?i)^BILL PAYMENT\\b.*?\\bTO\\s+(.+?)(?:\\s+REFERENCE\\b|\\s+MANDATE\\b|,)", "gives": "$1" },
                  { "matches": "(?i)^BILL PAYMENT\\b.*?\\bFROM\\s+([^,]+?)\\s*(?:,|\\s+REFERENCE\\b)", "gives": "$1" },
                  { "matches": "(?i)^PENDED\\b.*?\\bTO\\s+(.+?)(?:\\s+REFERENCE\\b|,)", "gives": "$1" },
                  { "matches": "(?i)^STANDING ORDER\\b.*?\\bTO\\s+(.+?)(?:\\s+REFERENCE\\b|\\s+MANDATE\\b|,)", "gives": "$1" },
                  { "matches": "(?i)^Third party payment\\b.*?\\bto\\s+(.+?)(?:\\s+Reference\\b|,)", "gives": "$1" },
                  { "matches": "(?i)^TRANSFER\\b.*?\\bTO\\s+(.+?)(?:\\s+REFERENCE\\b|,)", "gives": "$1" },
                  { "matches": "(?i)^TRANSFER\\b.*?\\bFROM\\s+([^,.]+?)\\s*(?:,|\\.|\\s+REFERENCE\\b)", "gives": "$1" }
                ]
              }
            },
            "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"], "zone": "UTC" },
            "description": [{ "read": "{Payee}", "cases": [{ "matches": "(?i)^(.*?),\\s*[\\d][\\d.,]*\\s*(?:GBP)?\\s*$", "gives": "$1" }] }, "{Payee}", "{Memo}"],
            "attributes": {
              "Transaction type": {
                "read": "{Payee}",
                "cases": [
                  { "matches": "(?i)^\\d+ Direct Debit", "gives": "Cashback" },
                  { "matches": "(?i)^MY OFFERS", "gives": "Cashback" },
                  { "matches": "(?i)^CARD PAYMENT TO", "gives": "Card payment" },
                  { "matches": "(?i)^DIRECT DEBIT", "gives": "Direct debit" },
                  { "matches": "(?i)^FASTER PAYMENTS RECEIPT", "gives": "Faster payment in" },
                  { "matches": "(?i)^PAYM\\b", "gives": "Paym" },
                  { "matches": "(?i)^BILL PAYMENT", "gives": "Bill payment" },
                  { "matches": "(?i)^STANDING ORDER", "gives": "Standing order" },
                  { "matches": "(?i)^Third party payment", "gives": "Third party payment" },
                  { "matches": "(?i)^TRANSFER\\b", "gives": "Transfer" },
                  { "matches": "(?i)^CASH\\b", "gives": "Cash" },
                  { "matches": "(?i)^CHEQUE\\b", "gives": "Cheque" },
                  { "matches": "(?i)^BANK GIRO CREDIT", "gives": "Bank giro credit" },
                  { "matches": "(?i)^CREDIT FROM", "gives": "Credit" },
                  { "matches": "(?i)^INTEREST", "gives": "Interest" },
                  { "matches": "(?i)^LOAN\\b", "gives": "Loan" },
                  { "matches": "(?i)^(MONTHLY ACCOUNT FEE|MAINTAINING THE ACCOUNT)", "gives": "Account fee" }
                ]
              },
              "Reference": {
                "read": "{Payee}",
                "cases": [{ "matches": "(?i)(?:REFERENCE|REF)\\b\\.?\\s*(.+?)\\s*(?:,|\\s+MANDATE\\b)", "gives": "$1" }]
              },
              "Mandate": { "read": "{Payee}", "cases": [{ "matches": "(?i)MANDATE NO\\s*(\\d+)", "gives": "$1" }] },
              "Posted date": { "read": "{Payee}", "cases": [{ "matches": "(?i)\\bON\\s+(\\d{2}-\\d{2}-\\d{4})", "gives": "$1" }] }
            },
            "lines": { "own": { "is": "own", "account": "chosen", "asset": { "currency": "GBP" }, "amount": "{Amount}" } }
          }
        },
        {
          "name": "The account's own fees",
          "if": [
            {
              "value": "{Payee}",
              "matches": "(?i)^(?!PENDED\\b.*?\\bTO\\s+(.+?)(?:\\s+REFERENCE\\b|,))(MONTHLY ACCOUNT FEE|MAINTAINING THE ACCOUNT|UNARRANGED|NON-STERLING|PENDED|PENDING)\\b"
            }
          ],
          "then": { "lines": { "other": { "is": "fee", "feeOf": "own" } } }
        },
        {
          "name": "A payment to or from a company",
          "if": [{ "value": "{person}", "matches": $COMPANY_NAME }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "{person}" } } } }
        },
        {
          "name": "A payment to or from a person",
          "if": [{ "value": "{person}", "blank": false }, { "value": "{person}", "matches": $COMPANY_NAME, "not": true }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "{person}", "owner": { "name": "{person}" } } } } }
        },
        {
          "name": "Anyone else",
          "then": {
            "lines": {
              "other": {
                "is": "claimed",
                "account": {
                  "name": [
                    {
                      "read": "{Payee}",
                      "cases": [
                        { "matches": "(?i)^\\d+ Direct Debit Payments?\\b", "gives": "Santander Cashback" },
                        { "matches": "(?i)^MY OFFERS\\b", "gives": "Santander Cashback" },
                        { "matches": "(?i)^DIRECT DEBIT INDEMNITY\\b", "gives": "Santander Direct Debit Indemnity" },
                        { "matches": "(?i)^DIRECT DEBIT REVERSAL\\b", "gives": "Santander Direct Debit Reversal" },
                        { "matches": "(?i)^DIRECT DEBIT PAYMENT TO\\s+(.+?)(?:\\s+REF\\b|\\s+MANDATE\\b|,)", "gives": "$1" },
                        { "matches": "(?i)^CARD PAYMENT TO\\s+(.+?)(?:,|\\s+ON\\b)", "gives": "$1" },
                        { "matches": "(?i)^CASH\\b", "gives": "Cash" },
                        { "matches": "(?i)^WITHDRAWAL\\b", "gives": "Cash" },
                        { "matches": "(?i)^CHEQUE\\b", "gives": "Cheque" },
                        { "matches": "(?i)^BANK GIRO CREDIT REF\\s+\\d*([^,]+?)\\s*,", "gives": "$1" },
                        { "matches": "(?i)^CREDIT FROM\\s+(.+?)(?:\\s+ON\\b|,)", "gives": "$1" },
                        { "matches": "(?i)^INTEREST\\b", "gives": "Santander Interest" },
                        { "matches": "(?i)^LOAN\\b", "gives": "Santander Loan" }
                      ]
                    },
                    "{Payee}",
                    "{Transfer Account}",
                    "{Category}"
                  ]
                }
              }
            }
          }
        }
      ]
    }
    """
