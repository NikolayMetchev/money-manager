package com.moneymanager.core.strategy

/**
 * Wise's transaction history (`transaction-history.csv`). Each row has both sides, Source and Target, and `Direction` says
 * which is the person's Wise balance. Every row books to the one account "Wise", which holds a balance in each currency. A
 * conversion between two of its balances (the same name on both sides, in different currencies) is a trade inside it. What Wise
 * charges is paid to "TransferWise" and is a fee; Wise paying interest is "Wise Interest", so it is never the Wise account
 * itself. The history calls a card payment `CARD_TRANSACTION-n` where the balance statement and the API say `CARD-n`, so the
 * same payment in two exports is one event. It leaves out the interest that each monthly assets fee is charged on, which is
 * a gap for a person to fill in.
 */
internal const val WISE_CSV =
    """
    {
      "name": "Wise CSV",
      "institution": "Wise",
      "recognise": {
        "kind": "csv",
        "columns": ["ID", "Status", "Direction", "Created on", "Finished on", "Source fee amount", "Source fee currency",
                    "Target fee amount", "Target fee currency", "Source name", "Source amount (after fees)", "Source currency",
                    "Target name", "Target amount (after fees)", "Target currency", "Exchange rate", "Reference", "Batch",
                    "Created by", "Category", "Note"]
      },
      "rules": [
        {
          "then": {
            "time": { "read": "{Created on}", "formats": ["yyyy-MM-dd HH:mm:ss"], "zone": "UTC" },
            "description": ["{Reference}", "{Note}", "{Category}", "{Target name}"],
            "identifiers": {
              "Wise ID": { "read": "{ID}", "cases": [{ "matches": "^CARD_TRANSACTION-(\\d+)$", "gives": "CARD-$1" }, { "matches": "^.+$", "gives": "$0" }] }
            },
            "attributes": {
              "Status": "{Status}",
              "Direction": "{Direction}",
              "Exchange rate": "{Exchange rate}",
              "Bank's category": "{Category}",
              "Notes": "{Note}",
              "Created by": "{Created by}"
            }
          }
        },
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Source amount (after fees)}", "sign": "+", "not": true }, { "value": "{Target amount (after fees)}", "sign": "+", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "name": "Interest the assets fee is charged on",
          "if": [{ "value": "{ID}", "matches": "^ACCRUAL_CHARGE-" }],
          "then": { "gaps": [{ "name": "Interest earned", "kind": "event" }] }
        },
        {
          "name": "Conversion between two balances",
          "if": [{ "value": "{Source name}", "blank": false }, { "value": "{Source name}", "is": "{Target name}" },
                 { "value": "{Source currency}", "is": "{Target currency}", "not": true }],
          "then": {
            "lines": {
              "own": { "exchanged": true },
              "other": {
                "is": "own", "account": { "name": "Wise" }, "asset": { "currency": "{Target currency}" },
                "amount": "{Target amount (after fees)}", "exchanged": true
              }
            }
          }
        },
        {
          "name": "Interest from Wise",
          "if": [{ "value": "{Direction}", "is": "IN" }, { "value": "{Source name}", "is": "Wise" }],
          "then": { "lines": { "other": { "account": { "name": "Wise Interest" } } } }
        },
        {
          "name": "Money in",
          "if": [{ "value": "{Direction}", "is": "IN" }],
          "then": {
            "lines": {
              "own": { "asset": { "currency": "{Target currency}" }, "amount": "{Target amount (after fees)}" },
              "other": { "account": { "name": "{Source name}" } }
            }
          }
        },
        {
          "name": "Charged by Wise",
          "if": [{ "value": "{Target name}", "matches": "^TransferWise$" }],
          "then": { "lines": { "other": { "is": "fee", "feeOf": "own", "amount": { "sum": ["{Source amount (after fees)}", "{Source fee amount}"] } } } }
        },
        {
          "name": "Fee on money out",
          "if": [{ "value": "{Direction}", "is": "OUT" }, { "value": "{Target name}", "matches": "^TransferWise$", "not": true }],
          "then": { "lines": { "sourceFee": { "is": "fee", "feeOf": "own", "amount": "{Source fee amount}" } } }
        },
        {
          "then": {
            "lines": {
              "own": {
                "is": "own",
                "account": { "name": "Wise" },
                "asset": { "currency": "{Source currency}" },
                "amount": { "sum": ["-{Source amount (after fees)}", "-{Source fee amount}"] }
              },
              "other": { "is": "claimed", "account": { "name": "{Target name}" } }
            }
          }
        }
      ]
    }
    """

/**
 * Wise's balance statement (`statement_<balance>_<currency>_<from>_<to>.csv`): a file for each currency, whose signed `Amount`
 * is what the balance moved by, any fee included, and `Running Balance` what it held after. It books to the same "Wise" account
 * as the history, under the same ids, in UK time. A balance that holds investments adds the columns ending `-0`. A conversion
 * is a row in each currency's statement: the debit books the trade, naming what it bought, and the credit is left out. The
 * statement lists the interest itself, so it leaves nothing for a person to fill in. A payee's IBAN or account number says who
 * was paid, whatever the payee is called.
 */
internal const val WISE_STATEMENT_CSV =
    """
    {
      "name": "Wise Statement CSV",
      "institution": "Wise",
      "recognise": {
        "kind": "csv",
        "columns": ["TransferWise ID", "Date", "Date Time", "Amount", "Currency", "Description", "Payment Reference", "Running Balance",
                    "Exchange From", "Exchange To", "Exchange Rate", "Payer Name", "Payee Name", "Payee Account Number", "Merchant",
                    "Card Last Four Digits", "Card Holder Full Name", "Attachment", "Note", "Total fees", "Exchange To Amount",
                    "Transaction Type", "Transaction Details Type"],
        "optional": ["Asset Base Currency Unit Price Amount-0", "Asset Base Currency Unit Price Currency-0", "Effective trade rate-0",
                     "Settlement Currency Unit Price Amount-0", "Settlement Currency Unit Price Currency-0", "Trade Side-0",
                     "Traded Asset Id Type-0", "Traded Asset Id Value-0", "Traded Units-0"]
      },
      "rules": [
        {
          "name": "The credit of a conversion",
          "if": [{ "value": "{Transaction Details Type}", "is": "CONVERSION" }, { "value": "{Amount}", "sign": "+" }],
          "then": { "skip": "The debit in the other currency's statement books the conversion" }
        },
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Amount}", "sign": "+", "not": true }, { "value": "{Amount}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "then": {
            "time": { "read": "{Date Time}", "formats": ["dd-MM-yyyy HH:mm:ss.SSS", "dd-MM-yyyy HH:mm:ss", "dd-MM-yyyy H:mm:ss"], "zone": "Europe/London" },
            "description": ["{Payment Reference}", "{Note}", "{Description}"],
            "identifiers": {
              "Wise ID": { "read": "{TransferWise ID}", "cases": [{ "matches": "^(?!ACCRUAL_CHECKOUT-).+$", "gives": "$0" }] },
              "Wise invoice": { "read": "{TransferWise ID}", "cases": [{ "matches": "^ACCRUAL_CHECKOUT-.+$", "gives": "$0" }] }
            },
            "attributes": {
              "Transaction type": "{Transaction Details Type}",
              "Exchange rate": "{Exchange Rate}",
              "Notes": "{Note}",
              "Card last four digits": "{Card Last Four Digits}"
            },
            "lines": {
              "balance": { "is": "balance", "account": { "name": "Wise" }, "asset": { "currency": "{Currency}" }, "amount": "{Running Balance}" }
            }
          }
        },
        {
          "name": "Conversion between two balances",
          "if": [{ "value": "{Transaction Details Type}", "is": "CONVERSION" }],
          "then": {
            "lines": {
              "own": { "exchanged": true },
              "other": {
                "is": "own", "account": { "name": "Wise" }, "asset": { "currency": "{Exchange To}" },
                "amount": "{Exchange To Amount}", "exchanged": true
              }
            }
          }
        },
        {
          "name": "Charged by Wise",
          "if": [{ "value": "{Transaction Details Type}", "is": "ACCRUAL_CHARGE" }],
          "then": { "lines": { "other": { "is": "fee", "feeOf": "own" } } }
        },
        {
          "name": "Interest from Wise",
          "if": [{ "value": "{Transaction Details Type}", "is": "ASSETS_DISTRIBUTION" }],
          "then": { "lines": { "other": { "account": { "name": "Wise Interest" } } } }
        },
        {
          "then": {
            "lines": {
              "own": { "is": "own", "account": { "name": "Wise" }, "asset": { "currency": "{Currency}" }, "amount": "{Amount}" },
              "other": {
                "is": "claimed",
                "account": { "name": ["{Merchant}", "{Payee Name}", "{Payer Name}", "{Description}"], "iban": "{Payee Account Number}" }
              }
            }
          }
        }
      ]
    }
    """

/**
 * Wise's API: profiles, each profile's balances, and each balance's statement, asked for in windows of at most 469 days. The
 * statement's amounts are decimal and signed, and `type` says which way the money went. Wise answers a statement request with
 * a challenge to sign, and gives statements only to profiles based in a few countries, which the profile's address says.
 * The profile's holder owns the Wise account.
 */
internal const val WISE_API =
    """
    {
      "name": "Wise",
      "institution": "Wise",
      "api": {
        "url": "https://api.wise.com",
        "connect": {
          "page": "https://wise.com/your-account/integrations-and-tools/api-tokens",
          "steps": ["Open the Wise API tokens page in your browser and sign in.",
                    "Create a new API token (read access is sufficient) and copy it.",
                    "Paste the token below and save.",
                    "Statements are protected by Strong Customer Authentication: generate a signing key below and register its public key in Wise (Settings → API tokens → Manage public keys).",
                    "Retrieving statements through the API is only supported for profiles based in the US, Canada, Australia, New Zealand, Singapore and Malaysia."]
        },
        "auth": { "token": { "challenge": {} } }
      },
      "requests": [
        {
          "name": "profiles",
          "path": "/v1/profiles",
          "items": "[*]",
          "rules": [
            {
              "if": [{ "value": "{details.firstName}", "blank": false }],
              "then": { "person": { "name": "{details.firstName} {details.lastName}", "ids": { "Wise profile id": "{id}" } } }
            }
          ]
        },
        {
          "name": "addresses",
          "for": "profiles",
          "path": "/v1/addresses/{@profiles.details.primaryAddress}"
        },
        {
          "name": "balances",
          "for": "profiles",
          "path": "/v4/profiles/{@profiles.id}/balances",
          "query": { "types": "STANDARD" },
          "items": "[*]"
        },
        {
          "name": "statements",
          "for": "balances",
          "if": [{ "value": "{@addresses[*].details.country}", "matches": "(?i)^(US|CA|AU|NZ|SG|MY)$" }],
          "path": "/v1/profiles/{@profiles.id}/balance-statements/{@balances.id}/statement.json",
          "query": { "currency": "{@balances.currency}", "type": "FLAT" },
          "items": "transactions",
          "window": { "from": "intervalStart", "to": "intervalEnd", "days": 469, "goBack": 2190 },
          "rules": [
            {
              "then": { "set": { "size": { "read": "{amount.value}", "cases": [{ "matches": "^-?(.+)$", "gives": "$1" }] } } }
            },
            {
              "name": "Money out",
              "if": [{ "value": "{type}", "is": "CREDIT", "not": true }],
              "then": { "lines": { "own": { "amount": "-{size}" } } }
            },
            {
              "then": {
                "time": { "read": "{date}", "formats": ["iso"] },
                "description": "{details.description}",
                "identifiers": { "Wise ID": "{referenceNumber}" },
                "lines": {
                  "own": {
                    "is": "own",
                    "account": {
                      "name": "Wise",
                      "owner": { "name": "{@profiles.details.firstName} {@profiles.details.lastName}", "ids": { "Wise profile id": "{@profiles.id}" } }
                    },
                    "asset": { "currency": "{amount.currency}" },
                    "amount": "{size}"
                  },
                  "other": { "is": "claimed", "account": { "name": ["{details.merchant.name}", "{details.senderName}"] } }
                }
              }
            }
          ]
        }
      ]
    }
    """
