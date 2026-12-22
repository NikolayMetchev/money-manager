package com.moneymanager.core.strategy

internal const val MONZO_CSV =
    """
    {
      "name": "Monzo CSV",
      "institution": "Monzo",
      "recognise": {
        "kind": "csv",
        "columns": ["Transaction ID", "Date", "Time", "Type", "Name", "Amount", "Currency", "Local currency", "Description"],
        "optional": [
          "Emoji", "Category", "Local amount", "Notes and #tags", "Address", "Receipt", "Category split", "Money Out", "Money In"
        ]
      },
      "rules": [
        {
          "then": {
            "time": { "read": "{Date} {Time}", "formats": ["dd/MM/yyyy HH:mm:ss"], "zone": "UTC" },
            "description": ["{Description}", "{Type}"],
            "identifiers": { "Monzo Transaction ID": "{Transaction ID}" },
            "attributes": {
              "Bank's category": "{Category}",
              "Notes and tags": "{Notes and #tags}",
              "Merchant address": "{Address}",
              "Receipt": "{Receipt}",
              "Transaction type": "{Type}"
            }
          }
        },
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Amount}", "sign": "+", "not": true }, { "value": "{Amount}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "name": "Foreign merchant",
          "if": [{ "value": "{Currency}", "is": "{Local currency}", "not": true }, { "value": "{Local amount}", "blank": false }],
          "then": { "lines": {
            "own": { "exchanged": true },
            "other": { "asset": { "currency": "{Local currency}" }, "amount": "-{Local amount}", "exchanged": true }
          } }
        },
        {
          "name": "Another Monzo customer",
          "if": [{ "value": "{Type}", "is": "Monzo-to-Monzo" }],
          "then": { "lines": { "other": { "account": { "name": "Monzo {Name}", "owner": { "name": "{Name}" } } } } }
        },
        {
          "then": {
            "lines": {
              "own": { "is": "own", "account": "chosen", "asset": { "currency": "{Currency}" }, "amount": "{Amount}" },
              "other": { "is": "claimed", "account": { "name": ["{Name}", "{Type}"] } }
            }
          }
        }
      ]
    }
    """

internal const val MONZO_API =
    """
    {
      "name": "Monzo",
      "institution": "Monzo",
      "api": {
        "url": "https://api.monzo.com",
        "connect": {
          "page": "https://developers.monzo.com/",
          "steps": ["Log in to the developer playground and approve the login in Monzo.",
                    "Copy the access token, paste it here, and approve API access in the Monzo app."]
        },
        "auth": { "token": {} }
      },
      "requests": [
        { "name": "accounts", "path": "/accounts", "items": "accounts" },
        {
          "name": "transactions",
          "for": "accounts",
          "path": "/transactions",
          "query": { "account_id": "{@accounts.id}" },
          "items": "transactions",
          "paging": { "kind": "last", "send": "before", "read": "created", "formats": ["iso"], "size": 100, "sizeParameter": "limit" },
          "rules": [
            {
              "name": "Receiving side of own currency conversion",
              "if": [{ "value": "{scheme}", "is": "multi_currency_account_conversion" }, { "value": "{amount}", "sign": "+" }],
              "then": { "skip": "The sending account reports the conversion" }
            },
            {
              "name": "Nothing moved",
              "if": [{ "value": "{amount}", "sign": "+", "not": true }, { "value": "{amount}", "sign": "-", "not": true }],
              "then": { "skip": "Moves nothing" }
            },
            {
              "name": "Rewards account",
              "if": [{ "value": "{@accounts.type}", "is": "uk_rewards" }],
              "then": { "set": { "ownName": "Monzo Rewards" } }
            },
            {
              "name": "Joint account",
              "if": [{ "value": "{@accounts.owners[1].user_id}", "blank": false }],
              "then": {
                "set": { "ownName": "Monzo Joint" },
                "account": {
                  "ids": { "Monzo account id": "{@accounts.id}" },
                  "owner": { "name": "{@accounts.owners[1].preferred_name}", "ids": { "Monzo user id": "{@accounts.owners[1].user_id}" } }
                }
              }
            },
            {
              "name": "Currency account",
              "if": [{ "value": "{@accounts.type}", "matches": "^uk_multi_currency" }],
              "then": { "set": { "ownName": "Monzo {@accounts.currency}" } }
            },
            {
              "then": { "set": { "ownName": "Monzo" } }
            },
            {
              "name": "Declined",
              "if": [{ "value": "{decline_reason}", "blank": false }],
              "then": { "void": "{decline_reason}" }
            },
            {
              "name": "Foreign amount",
              "if": [{ "value": "{local_currency}", "blank": false }, { "value": "{local_currency}", "is": "{currency}", "not": true },
                     { "value": "{local_amount}", "blank": false }],
              "then": {
                "lines": {
                  "own": { "exchanged": true },
                  "other": { "asset": { "currency": "{local_currency}" }, "amount": { "minor": "-{local_amount}", "of": "{local_currency}" }, "exchanged": true }
                }
              }
            },
            {
              "name": "ATM by fee details",
              "if": [{ "value": "{amount}", "sign": "-" }, { "value": "{atm_fees_detailed.fee_amount}", "blank": false }],
              "then": { "set": { "cash": "ATM" } }
            },
            {
              "name": "ATM by label",
              "if": [{ "value": "{amount}", "sign": "-" }, { "value": "{labels[*]}", "matches": "^withdrawal\\.atm" }],
              "then": { "set": { "cash": "ATM" } }
            },
            {
              "name": "ATM by merchant category code",
              "if": [{ "value": "{amount}", "sign": "-" }, { "value": "{metadata.mcc}", "is": "6011" }],
              "then": { "set": { "cash": "ATM" } }
            },
            {
              "name": "Unnamed cash withdrawal",
              "if": [{ "value": "{amount}", "sign": "-" }, { "value": "{category}", "is": "cash" },
                     { "value": "{merchant}", "blank": true }, { "value": "{merchant.name}", "blank": true }, { "value": "{counterparty.name}", "blank": true }],
              "then": { "set": { "cash": "ATM" } }
            },
            {
              "name": "ATM",
              "if": [{ "value": "{cash}", "blank": false }],
              "then": { "lines": { "other": { "account": { "name": "ATM", "ids": { "Built-in account": "ATM" } } } } }
            },
            {
              "name": "ATM charge",
              "if": [{ "value": "{atm_fees_detailed.fee_amount}", "sign": "+" }],
              "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": { "minor": "{atm_fees_detailed.fee_amount}", "of": "{currency}" } } } }
            },
            {
              "name": "Counterparty IBAN",
              "if": [{ "value": "{counterparty.account_number}", "matches": "^[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}$" }],
              "then": { "set": { "iban": "{counterparty.account_number}" } }
            },
            {
              "name": "Counterparty UK bank details",
              "if": [{ "value": "{counterparty.account_number}", "matches": "^\\d{8}$" }],
              "then": { "set": { "bankNumber": "{counterparty.account_number}" } }
            },
            {
              "name": "Stable counterparty identity",
              "if": [{ "value": "{counterparty.user_id}", "matches": "^anonuser_", "not": true }],
              "then": { "set": { "counterpartyId": "{counterparty.id}" } }
            },
            {
              "name": "Personal counterparty",
              "if": [{ "value": "{counterparty.beneficiary_account_type}", "matches": "(?i)^personal$" }],
              "then": {
                "lines": { "other": { "account": {
                  "name": ["{counterparty.name}", "{counterparty.account_name}"],
                  "bank": { "country": "GB", "code": "{counterparty.sort_code}", "number": "{bankNumber}" },
                  "iban": "{iban}",
                  "ids": { "Monzo account id": "{counterparty.account_id}", "Monzo counterparty id": "{counterpartyId}" },
                  "owner": { "name": "{counterparty.name}", "ids": { "Monzo user id": { "read": "{counterparty.user_id}", "cases": [{ "matches": "^user_.+", "gives": "$0" }] } } }
                } } }
              }
            },
            {
              "then": {
                "time": { "read": "{created}", "formats": ["iso"] },
                "description": ["{description}", "{merchant.name}", "{counterparty.name}"],
                "identifiers": { "Monzo Transaction ID": "{id}" },
                "attributes": { "Bank's category": "{category}", "Scheme": "{scheme}", "Notes": "{notes}" },
                "lines": {
                  "own": {
                    "is": "own",
                    "account": {
                      "name": "{ownName}",
                      "ids": { "Monzo account id": ["{account_id}", "{@accounts.id}"] },
                      "bank": { "country": "GB", "code": "{@accounts.sort_code}", "number": "{@accounts.account_number}" },
                      "owner": { "name": "{@accounts.owners[0].preferred_name}", "ids": { "Monzo user id": "{@accounts.owners[0].user_id}" } }
                    },
                    "asset": { "currency": "{currency}" },
                    "amount": { "minor": "{amount}", "of": "{currency}" }
                  },
                  "other": {
                    "is": "claimed",
                    "account": {
                      "name": ["{merchant.name}", "{counterparty.name}", "{counterparty.account_name}", "{description}"],
                      "bank": { "country": "GB", "code": "{counterparty.sort_code}", "number": "{bankNumber}" },
                      "iban": "{iban}",
                      "ids": { "Monzo account id": "{counterparty.account_id}", "Monzo counterparty id": "{counterpartyId}", "Monzo merchant id": ["{merchant.id}", "{merchant}"] }
                    }
                  }
                }
              }
            }
          ]
        }
      ]
    }
    """
