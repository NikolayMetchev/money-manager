package com.moneymanager.core.strategy

/**
 * Revolut's account statement (`account-statement_<from>_<to>_en-gb_<id>.csv`): a file for each currency, whose signed
 * `Amount` leaves out the `Fee` beside it, and whose `Balance` is what the currency held once the row completed. Every file
 * books to the one account "Revolut", which holds a balance in each currency, at the time the row started, in UTC.
 *
 * The two sides of an exchange are rows in two files, "Exchanged to USD" out of the euros and the same words into the dollars,
 * stamped with the same second. Each is half of an exchange, so matching joins them into one trade inside the Revolut account,
 * whichever file comes first; until the other file is added, what was received is on Unidentified. An exchange naming no
 * currency ("Transfer to Revolut Ltd") is half of one too. One that didn't complete is left out, as half of it never pairs.
 *
 * A top-up never says where the money came from, so its payer is left unnamed, for the paying bank's record to fill in. A
 * transfer names a person after "To", "Transfer from", "SWIFT Transfer to" or "Payment from": when that is the account's own
 * holder, the money went to another of their accounts. Cash machines are "ATM", and a transfer to Revolut's exchange is
 * "Revolut X". The export has no id, but the running balance makes each row unique, so the product, start time, type,
 * description, amount and balance are its id. A pending row has no balance yet and is left for a later export, as is a row that moves
 * nothing (closing a currency); a reverted, declined or failed one didn't happen.
 */
internal const val REVOLUT_CSV =
    """
    {
      "name": "Revolut CSV",
      "institution": "Revolut",
      "recognise": {
        "kind": "csv",
        "columns": ["Type", "Product", "Started Date", "Completed Date", "Description", "Amount", "Fee", "Currency", "State", "Balance"]
      },
      "rules": [
        {
          "name": "Pending",
          "if": [{ "value": "{State}", "is": "PENDING" }],
          "then": { "skip": "Has no balance yet: a later export holds it settled" }
        },
        {
          "name": "Moves nothing",
          "if": [{ "value": "{Amount}", "matches": "^-?0+(?:\\.0+)?$" }, { "value": "{Fee}", "matches": "^-?0+(?:\\.0+)?$" }],
          "then": { "skip": "Nothing moved: a closing row says only that the currency is empty" }
        },
        {
          "name": "An exchange that didn't complete",
          "if": [{ "value": "{Type}", "is": "Exchange" }, { "value": "{State}", "is": "COMPLETED", "not": true }],
          "then": { "skip": "No exchange happened, and half of one would never pair" }
        },
        {
          "then": {
            "time": { "read": "{Started Date}", "formats": ["yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"], "zone": "UTC" },
            "description": ["{Description}", "{Type}"],
            "identifiers": { "Revolut row": "{Product} {Started Date} {Type} {Description} {Currency} {Amount} {Balance}" },
            "attributes": { "Revolut type": "{Type}", "Product": "{Product}" },
            "lines": {
              "balance": {
                "is": "balance",
                "account": { "name": "Revolut" },
                "asset": { "currency": "{Currency}" },
                "amount": "{Balance}",
                "at": { "read": "{Completed Date}", "formats": ["yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"], "zone": "UTC" }
              }
            }
          }
        },
        {
          "name": "Didn't happen",
          "if": [{ "value": "{State}", "is": "COMPLETED", "not": true }],
          "then": { "void": "Revolut state {State}" }
        },
        {
          "name": "Half of an exchange",
          "if": [{ "value": "{Type}", "is": "Exchange" }],
          "then": { "lines": { "own": { "exchanged": true } }, "gaps": [{ "name": "The other half of the exchange", "kind": "part" }] }
        },
        {
          "name": "Charged by Revolut",
          "if": [{ "value": "{Type}", "is": "Fee" }],
          "then": { "lines": { "other": { "is": "fee", "feeOf": "own", "amount": "-{Amount}" } } }
        },
        {
          "name": "Fee beside the amount",
          "if": [{ "value": "{Fee}", "sign": "+" }],
          "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": "{Fee}" } } }
        },
        {
          "name": "Cash machine",
          "if": [{ "value": "{Type}", "is": "ATM" }],
          "then": { "lines": { "other": { "account": { "name": "ATM" } } } }
        },
        {
          "name": "To Revolut's exchange",
          "if": [{ "value": "{Type}", "is": "REVX_TRANSFER" }],
          "then": { "lines": { "other": { "account": { "name": "Revolut X" } } } }
        },
        {
          "name": "A top-up says nothing of the payer",
          "if": [{ "value": "{Description}", "matches": "(?i)\\btop-up\\b" }],
          "then": { "lines": { "other": { "is": "claimed" } } }
        },
        {
          "name": "A transfer to or from a company",
          "if": [{ "value": "{Type}", "is": "Exchange", "not": true },
                 { "value": "{Description}", "matches": "^(?:(?:International |SWIFT )?Transfer (?:to|from) |To |From |Payment from )\\S" },
                 { "value": "{Description}", "matches": $COMPANY_NAME }],
          "then": {
            "lines": {
              "other": {
                "account": {
                  "name": { "read": "{Description}", "cases": [{ "matches": "^(?:(?:International |SWIFT )?Transfer (?:to|from) |To |From |Payment from )\\s*(.+?)\\s*$", "gives": "$1" }] }
                }
              }
            }
          }
        },
        {
          "name": "A transfer to or from a person",
          "if": [{ "value": "{Type}", "is": "Exchange", "not": true },
                 { "value": "{Description}", "matches": "^(?:(?:International |SWIFT )?Transfer (?:to|from) |To |From |Payment from )\\S" },
                 { "value": "{Description}", "matches": $COMPANY_NAME, "not": true }],
          "then": {
            "lines": {
              "other": {
                "account": {
                  "name": { "read": "{Description}", "cases": [{ "matches": "^(?:(?:International |SWIFT )?Transfer (?:to|from) |To |From |Payment from )\\s*(.+?)\\s*$", "gives": "$1" }] },
                  "owner": { "name": { "read": "{Description}", "cases": [{ "matches": "^(?:(?:International |SWIFT )?Transfer (?:to|from) |To |From |Payment from )\\s*(.+?)\\s*$", "gives": "$1" }] } }
                }
              }
            }
          }
        },
        {
          "then": {
            "lines": {
              "own": {
                "is": "own",
                "account": { "name": "Revolut" },
                "asset": { "currency": "{Currency}" },
                "amount": { "sum": ["{Amount}", "-{Fee}"] }
              }
            }
          }
        },
        {
          "name": "Anyone else",
          "if": [{ "value": "{Type}", "is": "Exchange", "not": true }, { "value": "{Description}", "matches": "(?i)\\btop-up\\b", "not": true }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": ["{Description}", "{Type}"] } } } }
        }
      ]
    }
    """
