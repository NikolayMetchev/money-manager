package com.moneymanager.core.strategy

/** How card statements write a payment through Curve: `CRV*Sainsburys`, `Refund: CRV*NATIONAL LOTTERY   London   GBR`. */
private const val CURVE_THROUGH = """"(?i)^(?:Refund: |Refund reversal: |Cancellation: )?CRV\\*\\s*(.+?)(?:\\s{2,}.*)?$""""

/**
 * Curve's transaction export (`Transactions <dates>.csv`). Curve is a card that passes each payment on to another card, so a
 * row is money passing through the account "Curve": the card it names by its last four digits pays Curve, and Curve pays the
 * merchant, in what the card was charged (`Txn Amount (Funding Card)`, a Curve fee included). Those are the record's four
 * lines, in the order the money moved: the card, Curve in, Curve out, the merchant. The card's own statement writes the same
 * payment `CRV*<merchant>`, which Curve's account gives as its way of writing money through it, so the card's claim is met
 * by Curve's record, and Curve names the merchant. Four digits don't name an account: until a person says whose card it is,
 * or the card's statement meets the record, the card's side waits on Unidentified.
 *
 * Curve Cash, Curve's rewards, is a balance of points (`CPT`, Curve's own code) on the account "Curve Cash", and never passes
 * through Curve: a row with no `Type` earns points from Curve Cashback, and one paid with the Curve Cash card spends them on
 * the merchant. What was spent abroad, in what currency, and Curve's fee are kept as details. Times are UTC. The export has no
 * transaction id, and overlapping exports repeat a row exactly, so its time, card, amount, merchant and type identify it:
 * Curve Cash spent and given back in the same second differ only by type. A row of nothing, a card checked for £0, moves
 * nothing.
 */
internal const val CURVE_CSV =
    """
    {
      "name": "Curve CSV",
      "institution": "Curve",
      "recognise": {
        "kind": "csv",
        "columns": ["Export Format", "Date (YYYY-MM-DD as UTC)", "Time (HH:MM:SS as UTC)", "Merchant", "Txn Amount (Funding Card)",
                    "Txn Currency (Funding Card)", "Txn Amount (Foreign Spend)", "Txn Currency (Foreign Spend)", "Card Name",
                    "Card Last 4 Digits", "Type", "Category", "Notes", "Fees"]
      },
      "rules": [
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Txn Amount (Funding Card)}", "sign": "+", "not": true }, { "value": "{Txn Amount (Funding Card)}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "then": {
            "time": { "read": "{Date (YYYY-MM-DD as UTC)} {Time (HH:MM:SS as UTC)}", "formats": ["yyyy-MM-dd HH:mm:ss"], "zone": "UTC" },
            "description": "{Merchant}",
            "identifiers": { "Curve row": "{Date (YYYY-MM-DD as UTC)} {Time (HH:MM:SS as UTC)} {Card Last 4 Digits} {Txn Amount (Funding Card)} {Merchant} {Type}" },
            "attributes": {
              "Curve card": "{Card Name}",
              "Category": "{Category}",
              "Notes": "{Notes}",
              "Curve fee": "{Fees}",
              "Foreign amount": "{Txn Amount (Foreign Spend)}",
              "Foreign currency": "{Txn Currency (Foreign Spend)}"
            }
          }
        },
        {
          "name": "Curve Cash earned",
          "if": [{ "value": "{Card Name}", "is": "Curve Cash" }, { "value": "{Type}", "blank": true }],
          "then": { "lines": {
            "own": { "is": "own", "account": { "name": "Curve Cash" }, "asset": { "name": "Curve Cash", "ids": { "Curve asset code": "CPT" } },
                     "amount": "{Txn Amount (Funding Card)}" },
            "other": { "is": "claimed", "account": { "name": "Curve Cashback" }, "amount": "-{Txn Amount (Funding Card)}" }
          } }
        },
        {
          "name": "Curve Cash spent",
          "if": [{ "value": "{Card Name}", "is": "Curve Cash" }, { "value": "{Type}", "blank": false }],
          "then": { "lines": {
            "own": { "is": "own", "account": { "name": "Curve Cash" }, "asset": { "name": "Curve Cash", "ids": { "Curve asset code": "CPT" } },
                     "amount": "-{Txn Amount (Funding Card)}" },
            "other": { "is": "claimed", "account": { "name": "{Merchant}" }, "amount": "{Txn Amount (Funding Card)}" }
          } }
        },
        {
          "name": "A card payment through Curve",
          "if": [{ "value": "{Card Name}", "is": "Curve Cash", "not": true }],
          "then": { "lines": {
            "card": { "is": "claimed", "account": { "cardLastFour": "{Card Last 4 Digits}" }, "asset": { "currency": "{Txn Currency (Funding Card)}" },
                      "amount": "-{Txn Amount (Funding Card)}" },
            "in": { "is": "own", "account": { "name": "Curve", "through": [$CURVE_THROUGH] }, "asset": { "currency": "{Txn Currency (Funding Card)}" },
                    "amount": "{Txn Amount (Funding Card)}" },
            "out": { "is": "own", "account": { "name": "Curve" }, "asset": { "currency": "{Txn Currency (Funding Card)}" },
                     "amount": "-{Txn Amount (Funding Card)}" },
            "shop": { "is": "claimed", "account": { "name": "{Merchant}" }, "asset": { "currency": "{Txn Currency (Funding Card)}" },
                      "amount": "{Txn Amount (Funding Card)}" }
          } }
        }
      ],
      "order": ["card", "in", "out", "shop"]
    }
    """

/**
 * Curve's older export (`Transaction History <date>.csv`), which the newer one replaced: dated without a time, in the
 * merchant's amount and currency, and with no Curve Cash. Each row passes through the account "Curve" as in [CURVE_CSV]. Its
 * first column, a running row number with no heading, changes between exports, so the rest of the row identifies it.
 */
internal const val CURVE_HISTORY_CSV =
    """
    {
      "name": "Curve Transaction History CSV",
      "institution": "Curve",
      "recognise": {
        "kind": "csv",
        "columns": ["Created Date", "Merchant Name", "Funding Card Last 4 Digits", "Merchant MCC Code", "Txn Currency", "Txn Amount"]
      },
      "rules": [
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Txn Amount}", "sign": "+", "not": true }, { "value": "{Txn Amount}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "then": {
            "time": { "read": "{Created Date}", "formats": ["yyyy-MM-dd"] },
            "description": "{Merchant Name}",
            "identifiers": { "Curve history row": "{Created Date} {Funding Card Last 4 Digits} {Txn Currency} {Txn Amount} {Merchant Name}" },
            "attributes": { "Merchant category code": "{Merchant MCC Code}" },
            "lines": {
              "card": { "is": "claimed", "account": { "cardLastFour": "{Funding Card Last 4 Digits}" }, "asset": { "currency": "{Txn Currency}" },
                        "amount": "-{Txn Amount}" },
              "in": { "is": "own", "account": { "name": "Curve", "through": [$CURVE_THROUGH] }, "asset": { "currency": "{Txn Currency}" },
                      "amount": "{Txn Amount}" },
              "out": { "is": "own", "account": { "name": "Curve" }, "asset": { "currency": "{Txn Currency}" }, "amount": "-{Txn Amount}" },
              "shop": { "is": "claimed", "account": { "name": "{Merchant Name}" }, "asset": { "currency": "{Txn Currency}" },
                        "amount": "{Txn Amount}" }
            }
          }
        }
      ],
      "order": ["card", "in", "out", "shop"]
    }
    """
