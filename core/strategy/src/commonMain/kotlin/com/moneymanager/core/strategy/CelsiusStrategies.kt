package com.moneymanager.core.strategy

/**
 * Celsius Network's transaction export (`transactions-export-<uuid>.csv`): one row for each movement on the one Celsius
 * wallet, "Celsius Network", the name Koinly and Accointing give it. The amount is signed, in UTC to the minute. The header
 * has a space after each comma. A reward comes from "Celsius Rewards". A transfer in or a withdrawal never says where the coin
 * came from or went, so it is left for the other wallet's record. A withdrawal Celsius never confirmed (`Confirmed` is `No`)
 * was tried again in a new row, so it stays on record but is void. A row of a type this doesn't know can't be read, rather
 * than leaving a balance silently wrong.
 */
internal const val CELSIUS_CSV =
    """
    {
      "name": "Celsius CSV",
      "institution": "Celsius Network",
      "recognise": {
        "kind": "csv",
        "columns": [
          "Internal id", "Date and time", "Transaction type", "Coin type", "Coin amount", "USD Value", "Original Reward Coin",
          "Reward Amount In Original Coin", "Confirmed"
        ]
      },
      "rules": [
        {
          "then": {
            "time": { "read": "{Date and time}", "formats": ["MMMM d, yyyy h:mm a", "MMMM d, yyyy"], "zone": "UTC" },
            "description": "{Transaction type}",
            "identifiers": { "Celsius id": "{Internal id}" },
            "attributes": {
              "Celsius type": "{Transaction type}", "USD value": "{USD Value}", "Original reward coin": "{Original Reward Coin}",
              "Original reward amount": "{Reward Amount In Original Coin}"
            },
            "lines": {
              "own": {
                "is": "own",
                "account": { "name": "Celsius Network" },
                "asset": { "ids": { "Celsius asset code": "{Coin type}" } },
                "amount": "{Coin amount}"
              }
            }
          }
        },
        {
          "name": "Not confirmed",
          "if": [{ "value": "{Confirmed}", "is": "No" }],
          "then": { "void": "Not confirmed by Celsius" }
        },
        {
          "name": "A reward",
          "if": [{ "value": "{Transaction type}", "matches": "Reward$" }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Celsius Rewards" } } } }
        },
        {
          "name": "Money in or out says nothing of the other wallet",
          "if": [{ "value": "{Transaction type}", "is": ["Transfer", "Withdrawal"] }],
          "then": { "lines": { "other": { "is": "claimed" } } }
        }
      ]
    }
    """
