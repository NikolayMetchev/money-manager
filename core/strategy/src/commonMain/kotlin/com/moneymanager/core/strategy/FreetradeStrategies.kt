package com.moneymanager.core.strategy

/** The file's name naming the ISA as a word of its own, so that `visa.csv` isn't one. */
private const val FREETRADE_ISA = """(?i)(?:^|[^a-z])ISA(?:[^a-z]|$)"""

/** The file's name naming the general investment account. */
private const val FREETRADE_GIA = """(?i)(?:^|[^a-z])GIA(?:[^a-z]|$)"""

/** The account every row of the file belongs to, from the file's name. */
private const val FREETRADE_ACCOUNT =
    """{ "read": "{@file}", "cases": [{ "matches": "$FREETRADE_ISA", "gives": "Freetrade ISA" }, { "matches": "$FREETRADE_GIA", "gives": "Freetrade GIA" }] }"""

/**
 * Freetrade's activity export (`freetrade_ISA_all_activity_…csv`). Each account type exports its own file with the same
 * columns, and nothing inside says which it is, so the file's name gives the account, "Freetrade ISA" or "Freetrade GIA". A
 * file whose name says neither isn't recognised rather than guessed. Times are UTC, to the millisecond.
 *
 * Every amount is positive, so `Type` and `Buy / Sell` give the sign. A row of a type this doesn't know says nothing of where
 * its money went, so it can't be read, rather than leaving a balance silently wrong. An order trades the account's cash for
 * shares, named by their ticker. Its total already includes its stamp duty and FX fee, which are only kept as attributes: as
 * fees they would be charged twice. A dividend, which names a ticker and a quantity too, stays cash. A free share is paid for
 * by "Freetrade Free Shares", as it costs the account's cash nothing. A top-up or a withdrawal never says which bank the money
 * came from or went to, so it is left for the bank's record to fill in. A dividend, and a REIT's property income distribution,
 * comes from "Freetrade Dividends", and interest from "Freetrade Interest". A monthly statement moves no money.
 */
internal const val FREETRADE_CSV =
    """
    {
      "name": "Freetrade CSV",
      "institution": "Freetrade",
      "recognise": {
        "kind": "csv",
        "columns": [
          "Title", "Type", "Timestamp", "Account Currency", "Total Amount in Account Currency", "Buy / Sell", "Ticker", "ISIN",
          "Price per Share in Account Currency", "Stamp Duty", "Quantity", "Venue", "Order ID", "Order Type", "Instrument Currency",
          "Total Amount in Instrument Currency", "Price per Share", "FX Rate", "Base FX Rate", "FX Fee (BPS)", "FX Fee Amount",
          "Dividend Ex Date", "Dividend Pay Date", "Dividend Eligible Quantity", "Dividend Amount Per Share",
          "Dividend Gross Distribution Amount", "Dividend Net Distribution Amount", "Dividend Withheld Tax Percentage",
          "Dividend Withheld Tax Amount", "Stock Split Ex Date", "Stock Split Pay Date", "Stock Split New ISIN",
          "Stock Split Rate of Share Outturn From", "Stock Split Rate of Share Outturn To",
          "Stock Split Maintain Holding of Initial ISIN", "Stock Split New Share Quantity",
          "Stock Split Rate of Cash Outturn Amount", "Stock Split Rate of Cash Outturn Currency",
          "Stock Split Cash Outturn Received Amount", "Stock Split Has Fractional Payout",
          "Stock Split Rate of Fractional Payout Amount", "Stock Split Rate of Fractional Payout Currency",
          "Stock Split Fractional Payout Cash Received Amount", "Stock Split Fractional Payout Cash Received Currency"
        ],
        "if": [{ "value": "{@file}", "matches": "(?i)(?:^|[^a-z])(?:ISA|GIA)(?:[^a-z]|$)" }]
      },
      "rules": [
        {
          "name": "A statement moves no money",
          "if": [{ "value": "{Type}", "is": "MONTHLY_STATEMENT" }],
          "then": { "skip": "A monthly statement moves no money" }
        },
        {
          "then": {
            "time": { "read": "{Timestamp}", "formats": ["yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd"], "zone": "UTC" },
            "description": "{Title}",
            "identifiers": { "Freetrade row": "{Timestamp} {Type} {Total Amount in Account Currency}" },
            "attributes": {
              "Freetrade type": "{Type}", "Freetrade order": "{Order ID}", "Ticker": "{Ticker}", "ISIN": "{ISIN}", "Venue": "{Venue}",
              "Stamp duty": "{Stamp Duty}", "FX fee": "{FX Fee Amount}", "Withheld tax": "{Dividend Withheld Tax Amount}"
            }
          }
        },
        {
          "name": "A free share",
          "if": [{ "value": "{Type}", "is": "FREESHARE_ORDER" }],
          "then": {
            "lines": {
              "cash": {
                "is": "claimed",
                "account": { "name": "Freetrade Free Shares" },
                "asset": { "currency": "{Account Currency}" },
                "amount": "-{Total Amount in Account Currency}",
                "exchanged": true
              }
            }
          }
        },
        {
          "name": "A sale",
          "if": [{ "value": "{Type}", "is": "ORDER" }, { "value": "{Buy / Sell}", "is": "SELL" }],
          "then": {
            "lines": {
              "shares": { "amount": "-{Quantity}" },
              "cash": { "amount": "{Total Amount in Account Currency}" }
            }
          }
        },
        {
          "name": "An order trades cash for shares",
          "if": [{ "value": "{Type}", "is": ["ORDER", "FREESHARE_ORDER"] }],
          "then": {
            "lines": {
              "cash": {
                "is": "own",
                "account": { "name": $FREETRADE_ACCOUNT },
                "asset": { "currency": "{Account Currency}" },
                "amount": "-{Total Amount in Account Currency}",
                "exchanged": true
              },
              "shares": {
                "is": "own",
                "account": { "name": $FREETRADE_ACCOUNT },
                "asset": { "ticker": "{Ticker}" },
                "amount": "{Quantity}",
                "exchanged": true
              }
            }
          }
        },
        {
          "name": "Money out",
          "if": [{ "value": "{Type}", "is": "WITHDRAWAL" }],
          "then": { "lines": { "own": { "amount": "-{Total Amount in Account Currency}" }, "other": { "is": "claimed" } } }
        },
        {
          "name": "A top-up says nothing of the bank",
          "if": [{ "value": "{Type}", "is": "TOP_UP" }],
          "then": { "lines": { "other": { "is": "claimed" } } }
        },
        {
          "name": "Interest",
          "if": [{ "value": "{Type}", "is": "INTEREST_FROM_CASH" }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Freetrade Interest" } } } }
        },
        {
          "name": "A dividend",
          "if": [{ "value": "{Type}", "is": ["DIVIDEND", "PROPERTY"] }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Freetrade Dividends" } } } }
        },
        {
          "name": "Cash in or out",
          "if": [{ "value": "{Type}", "is": ["ORDER", "FREESHARE_ORDER"], "not": true }],
          "then": {
            "lines": {
              "own": {
                "is": "own",
                "account": { "name": $FREETRADE_ACCOUNT },
                "asset": { "currency": "{Account Currency}" },
                "amount": "{Total Amount in Account Currency}"
              }
            }
          }
        }
      ]
    }
    """
