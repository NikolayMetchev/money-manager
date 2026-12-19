package com.moneymanager.core.strategy

/**
 * Starling's API. One token lists the accounts; each account's identifiers say its sort code and number, and its feed is
 * asked for by the account and its default category. Amounts are minor units, and `direction` says which way the money
 * went. The account holder is one person, who owns every account. The feed was once asked for at other paths, which
 * responses kept from then still name.
 */
internal const val STARLING_API =
    """
    {
      "name": "Starling",
      "institution": "Starling",
      "api": {
        "url": "https://api.starlingbank.com",
        "connect": {
          "page": "https://developer.starlingbank.com/",
          "steps": ["Open the Starling Developer portal in your browser and sign in with your Starling account.",
                    "Create a personal access token with the account:read, transaction:read and account-holder-name:read scopes.",
                    "Copy the token, paste it here and save."]
        },
        "auth": { "token": {} }
      },
      "requests": [
        { "name": "accounts", "path": "/api/v2/accounts", "items": "accounts" },
        {
          "name": "holder",
          "path": "/api/v2/account-holder/individual",
          "rules": [{ "then": { "person": { "name": "{firstName} {lastName}" } } }]
        },
        {
          "name": "identifiers",
          "for": "accounts",
          "path": "/api/v2/accounts/{@accounts.accountUid}/identifiers",
          "rules": [
            {
              "then": {
                "account": {
                  "ids": { "Starling account id": "{@accounts.accountUid}" },
                  "bank": { "country": "GB", "code": "{bankIdentifier}", "number": "{accountIdentifier}" },
                  "iban": "{iban}"
                }
              }
            }
          ]
        },
        {
          "name": "feed",
          "for": "accounts",
          "path": "/api/v2/feed/account/{@accounts.accountUid}/category/{@accounts.defaultCategory}/paginated-transactions",
          "earlierPaths": [
            "/api/v2/feed/account/{@accounts.accountUid}/category/{@accounts.defaultCategory}",
            "/api/v2/feed/account/{@accounts.accountUid}/category/{@accounts.defaultCategory}/transactions-between"
          ],
          "items": "feedItems",
          "window": { "from": "minTransactionTimestamp", "to": "maxTransactionTimestamp", "goBack": 7300 },
          "paging": { "kind": "token", "send": "cursor", "read": "links.next", "link": true, "linkQuery": ["cursor", "pageToFetch"] },
          "rules": [
            {
              "name": "Declined",
              "if": [{ "value": "{status}", "is": "DECLINED" }],
              "then": { "void": "Declined" }
            },
            {
              "name": "Money out",
              "if": [{ "value": "{direction}", "is": "OUT" }],
              "then": { "set": { "signed": "-{amount.minorUnits}" } }
            },
            {
              "then": { "set": { "signed": "{amount.minorUnits}" } }
            },
            {
              "name": "A person",
              "if": [{ "value": "{counterPartyType}", "matches": "^(Personal|PAYEE|SENDER)$" }],
              "then": {
                "lines": {
                  "other": {
                    "is": "claimed",
                    "account": {
                      "name": ["{counterPartyName}", "{reference}"],
                      "bank": { "country": "GB", "code": "{counterPartySubEntityIdentifier}", "number": "{counterPartySubEntitySubIdentifier}" },
                      "ids": { "Starling counterparty id": "{counterPartyUid}" },
                      "owner": { "name": "{counterPartyName}", "ids": { "Starling counterparty id": "{counterPartyUid}" } }
                    }
                  }
                }
              }
            },
            {
              "then": {
                "time": { "read": "{transactionTime}", "formats": ["iso"] },
                "description": ["{reference}", "{counterPartyName}"],
                "identifiers": { "Starling feed item": "{feedItemUid}" },
                "lines": {
                  "own": {
                    "is": "own",
                    "account": {
                      "name": "Starling",
                      "ids": { "Starling account id": "{@accounts.accountUid}" },
                      "owner": { "name": "{@holder[*].firstName} {@holder[*].lastName}" }
                    },
                    "asset": { "currency": "{amount.currency}" },
                    "amount": { "minor": "{signed}", "of": "{amount.currency}" }
                  },
                  "other": {
                    "is": "claimed",
                    "account": {
                      "name": ["{counterPartyName}", "{reference}"],
                      "bank": { "country": "GB", "code": "{counterPartySubEntityIdentifier}", "number": "{counterPartySubEntitySubIdentifier}" },
                      "ids": { "Starling counterparty id": "{counterPartyUid}" }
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
