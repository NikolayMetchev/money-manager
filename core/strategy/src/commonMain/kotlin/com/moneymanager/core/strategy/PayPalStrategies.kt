package com.moneymanager.core.strategy

/**
 * PayPal's activity download (`Download.CSV`, or a date range such as `2025-05-04-2026-05-03.CSV`), the current export and
 * the older one without its last five columns. Every row moves money into or out of the one account "PayPal", which holds a
 * balance in each currency, by its signed `Total` (the older export has only the `Amount`), as its `Balance` column moves.
 * PayPal's `Fees` go to PayPal's fee account, and whoever the row names paid or was paid the rest: the `Total` is usually
 * the `Amount`, the fee having come out of the other side's money, but where it is the `Amount` less the fee, the fee was
 * this account's. Times are the profile's, in the zone the `Time zone` column names by
 * abbreviation: an abbreviation is one offset, so BST is always an hour ahead.
 *
 * A payment funded by a card is two rows: the payment to whoever PayPal names, and a "General Credit Card Deposit" of the same
 * amount that names no card. So the deposit's payer is left unnamed, and the card's own statement, which says the money went
 * `PAYPAL *<merchant>`, fills it in: PayPal's account gives that way of writing it, so the card's claim is met by the deposit,
 * and the payment names the real payee and the currency paid. Until the card's statement is added the card's money waits on
 * Unidentified. Refunds go back to the card the same way, and money to and from a bank names no bank either. A currency
 * conversion is a row in each currency, in the same second: one trade on the PayPal account. PayPal's own corrections name
 * "PayPal" itself, which is PayPal the company, not the account.
 *
 * Authorisations, holds, orders, invoices and requests for money move nothing, and a refused card deposit didn't happen. The
 * older export lists every withdrawal to a bank twice, the row that moved the money and, seconds later, a `Completed` echo
 * that moved nothing; only that export lacks a Transaction ID.
 */
internal const val PAYPAL_CSV =
    """
    {
      "name": "PayPal CSV",
      "institution": "PayPal",
      "recognise": {
        "kind": "csv",
        "columns": ["Date", "Time", "Time zone", "Name", "Type", "Status", "Currency", "Amount", "Receipt ID", "Balance"],
        "optional": ["Fees", "Total", "Exchange Rate", "Transaction ID", "Item Title"]
      },
      "rules": [
        {
          "name": "Not a movement",
          "if": [{ "value": "{Type}", "is": ["General Authorisation", "Void of Authorisation", "Account Hold for Open Authorisation",
                                             "Reversal of General Account Hold", "Order", "Invoice Received", "Request Received"] }],
          "then": { "skip": "Moves nothing: {Type}" }
        },
        {
          "name": "The echo of a withdrawal",
          "if": [{ "value": "{Type}", "is": "General Withdrawal" }, { "value": "{Status}", "is": "Completed" },
                 { "value": "{Transaction ID}", "blank": true }],
          "then": { "skip": "The older export repeats a withdrawal once it completes, and the repeat moves nothing" }
        },
        {
          "then": {
            "time": {
              "read": "{Date} {Time}",
              "formats": ["dd/MM/yyyy HH:mm:ss"],
              "zone": { "read": "{Time zone}", "cases": [
                { "matches": "^GMT$", "gives": "UTC" }, { "matches": "^BST$", "gives": "+01:00" },
                { "matches": "^CET$", "gives": "+01:00" }, { "matches": "^CEST$", "gives": "+02:00" },
                { "matches": "^EST$", "gives": "-05:00" }, { "matches": "^EDT$", "gives": "-04:00" },
                { "matches": "^CST$", "gives": "-06:00" }, { "matches": "^CDT$", "gives": "-05:00" },
                { "matches": "^MST$", "gives": "-07:00" }, { "matches": "^MDT$", "gives": "-06:00" },
                { "matches": "^PST$", "gives": "-08:00" }, { "matches": "^PDT$", "gives": "-07:00" },
                { "matches": "^AEST$", "gives": "+10:00" }, { "matches": "^AEDT$", "gives": "+11:00" }
              ] }
            },
            "description": ["{Name}", "{Type}"],
            "identifiers": { "PayPal transaction id": "{Transaction ID}" },
            "attributes": { "PayPal type": "{Type}", "PayPal status": "{Status}", "Item": "{Item Title}" },
            "lines": {
              "balance": { "is": "balance", "account": { "name": "PayPal" }, "asset": { "currency": "{Currency}" }, "amount": "{Balance}" }
            }
          }
        },
        {
          "name": "Refused",
          "if": [{ "value": "{Status}", "is": "Refused" }],
          "then": { "void": "PayPal refused it" }
        },
        {
          "name": "A currency conversion",
          "if": [{ "value": "{Type}", "is": "General Currency Conversion" }],
          "then": { "record": "{Date} {Time} {Time zone} conversion", "lines": { "own": { "exchanged": true } } }
        },
        {
          "name": "A card or a bank, which the row doesn't name",
          "if": [{ "value": "{Type}", "is": ["General Credit Card Deposit", "General Credit Card Withdrawal", "General Withdrawal",
                                             "User Initiated Withdrawal", "Bank deposit to PayPal account", "Reversal of ACH Deposit"] }],
          "then": { "lines": { "other": { "is": "claimed", "amount": "-{Amount}" } } }
        },
        {
          "name": "PayPal itself",
          "if": [{ "value": "{Name}", "matches": "^PayPal(?: \\(.*)?$" }],
          "then": { "lines": { "other": { "account": { "name": "PayPal Adjustments" } } } }
        },
        {
          "then": {
            "lines": {
              "own": {
                "is": "own",
                "account": {
                  "name": "PayPal",
                  "through": ["(?i)^(?:Refund: |Refund reversal: |Cancellation: )?(?:[A-Z]{2,4}\\*)?PAYPAL\\s*\\*\\s*(.+?)(?:\\s{2,}.*)?$"]
                },
                "asset": { "currency": "{Currency}" },
                "amount": ["{Total}", "{Amount}"]
              }
            }
          }
        },
        {
          "name": "PayPal's fee",
          "if": [{ "value": "{Fees}", "blank": false }],
          "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": "-{Fees}" } } }
        },
        {
          "name": "Whoever the row names",
          "if": [{ "value": "{Type}", "is": ["General Currency Conversion", "General Credit Card Deposit", "General Credit Card Withdrawal",
                                             "General Withdrawal", "User Initiated Withdrawal", "Bank deposit to PayPal account",
                                             "Reversal of ACH Deposit"], "not": true }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": ["{Name}", "{Type}"] },
                                         "amount": [{ "sum": ["-{Total}", "{Fees}"] }, "-{Amount}"] } } }
        }
      ]
    }
    """

/**
 * PayPal's Transaction Search, with a REST app's client id and secret, exchanged for a token before the download. It books to
 * the same account "PayPal" as the activity download, a balance in each currency it lists, asking for each currency's items
 * in windows of 31 days, the most PayPal allows, over the three years it keeps. An item's amount is what moved, and PayPal's
 * fee comes off the account on top of it. A currency conversion is an item in each currency, at the same moment: one trade. A
 * denied item didn't happen.
 */
internal const val PAYPAL_API =
    """
    {
      "name": "PayPal API",
      "institution": "PayPal",
      "api": {
        "url": "https://api-m.paypal.com",
        "connect": {
          "page": "https://developer.paypal.com/dashboard/applications/live",
          "steps": ["Open the PayPal Developer Dashboard and log in with your PayPal account. Live REST apps need a PayPal business account (upgrading a personal account is free).",
                    "Under Apps & Credentials, switch to Live and create an app (type: Merchant).",
                    "In the app's features, tick Transaction Search and save. PayPal can take a few hours to grant it.",
                    "Copy the app's Client ID and Secret, paste them below and save."]
        },
        "auth": { "exchange": { "url": "/v1/oauth2/token" } }
      },
      "requests": [
        {
          "name": "balances",
          "path": "/v1/reporting/balances",
          "items": "balances"
        },
        {
          "name": "transactions",
          "for": "balances",
          "path": "/v1/reporting/transactions",
          "query": { "transaction_currency": "{@balances.currency}", "fields": "all", "balance_affecting_records_only": "Y" },
          "items": "transaction_details",
          "window": { "from": "start_date", "to": "end_date", "days": 31, "goBack": 1060 },
          "paging": { "kind": "offset", "send": "page", "pages": true, "size": 500, "sizeParameter": "page_size" },
          "rules": [
            {
              "then": {
                "time": { "read": "{transaction_info.transaction_initiation_date}", "formats": ["iso", "yyyy-MM-dd'T'HH:mm:ssZ"] },
                "description": ["{transaction_info.transaction_subject}", "{payer_info.payer_name.alternate_full_name}"],
                "identifiers": { "PayPal transaction id": "{transaction_info.transaction_id}" },
                "attributes": { "PayPal event code": "{transaction_info.transaction_event_code}", "Payer email": "{payer_info.email_address}" },
                "lines": {
                  "balance": {
                    "is": "balance",
                    "account": { "name": "PayPal" },
                    "asset": { "currency": "{transaction_info.ending_balance.currency_code}" },
                    "amount": "{transaction_info.ending_balance.value}"
                  }
                }
              }
            },
            {
              "name": "Denied",
              "if": [{ "value": "{transaction_info.transaction_status}", "is": "D" }],
              "then": { "void": "PayPal denied it" }
            },
            {
              "name": "A currency conversion",
              "if": [{ "value": "{transaction_info.transaction_event_code}", "matches": "^T02" }],
              "then": { "record": "{transaction_info.transaction_initiation_date} conversion", "lines": { "own": { "exchanged": true } } }
            },
            {
              "then": {
                "lines": {
                  "own": {
                    "is": "own",
                    "account": { "name": "PayPal" },
                    "asset": { "currency": "{transaction_info.transaction_amount.currency_code}" },
                    "amount": { "sum": ["{transaction_info.transaction_amount.value}", "{transaction_info.fee_amount.value}"] }
                  }
                }
              }
            },
            {
              "name": "PayPal's fee",
              "if": [{ "value": "{transaction_info.fee_amount.value}", "blank": false }],
              "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": "-{transaction_info.fee_amount.value}" } } }
            },
            {
              "name": "Whoever paid or was paid",
              "if": [{ "value": "{transaction_info.transaction_event_code}", "matches": "^T02", "not": true }],
              "then": {
                "lines": {
                  "other": {
                    "is": "claimed",
                    "account": { "name": "{payer_info.payer_name.alternate_full_name}" },
                    "amount": "-{transaction_info.transaction_amount.value}"
                  }
                }
              }
            }
          ]
        }
      ]
    }
    """
