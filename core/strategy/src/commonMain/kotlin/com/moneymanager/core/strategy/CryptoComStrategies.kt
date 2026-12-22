package com.moneymanager.core.strategy

/** The columns of all three of Crypto.com's app exports. Older exports have no `Transaction Hash`. */
private const val CRYPTO_COM_COLUMNS =
    """
        "columns": [
          "Timestamp (UTC)", "Transaction Description", "Currency", "Amount", "To Currency", "To Amount", "Native Currency",
          "Native Amount", "Native Amount (in USD)", "Transaction Kind"
        ],
        "optional": ["Transaction Hash"]
    """

/** When a row of any of Crypto.com's app exports happened. */
private const val CRYPTO_COM_TIME = """{ "read": "{Timestamp (UTC)}", "formats": ["yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"], "zone": "UTC" }"""

/** How the cash and crypto exports both identify a conversion between them, which each records. */
private const val CRYPTO_COM_CONVERSION = """"Crypto.com conversion": "{Timestamp (UTC)} {To Currency} {To Amount}""""

// What the exchange took as its fee, which it signs either way: it comes off the side of the trade in its asset.
private const val CRYPTO_COM_FEE_PAID = """{ "read": "{fees}", "cases": [{ "matches": "^-?(.+)$", "gives": "-$1" }] }"""

/**
 * Crypto.com's card statement (`card_transactions_record_<date>.csv`). Every row is on the account "Crypto.com Card", in what
 * the card settled (`Native Amount`, signed). A merchant paid in another currency (`Currency`, `Amount`) is paid in that, and
 * the card exchanged its own for it. A top-up says only that money arrived ("GBP Deposit", or "GBP -> GBP" in older exports),
 * never from which wallet, so it is left for the wallet's record to fill in; a top-up from another currency ("TGBP -> GBP")
 * names the conversion that paid it. Anyone else is named by the description. The three exports share their columns: a card
 * file is known by its name, or by rows with no kind. The export has no id. A
 * row's time isn't one either: it is when the card was used in an export made that week, and when the shop charged it in a
 * later one, up to three days after. So it sets a matching window, by which two exports still list one payment.
 */
internal const val CRYPTO_COM_CARD_CSV =
    """
    {
      "name": "Crypto.com Card CSV",
      "institution": "Crypto.com",
      "settings": { "matchingWindow": 3 },
      "recognise": {
        "kind": "csv",
        $CRYPTO_COM_COLUMNS,
        "if": [
          { "value": "{@file}", "matches": "^(?:fiat|cash|crypto)_transactions_record_", "not": true },
          { "value": "{Transaction Kind}", "blank": true }
        ]
      },
      "rules": [
        {
          "then": {
            "time": $CRYPTO_COM_TIME,
            "description": "{Transaction Description}",
            "attributes": { "Transaction hash": "{Transaction Hash}", "Worth in USD": "{Native Amount (in USD)}" },
            "lines": {
              "own": { "is": "own", "account": { "name": "Crypto.com Card" }, "asset": { "currency": "{Native Currency}" }, "amount": "{Native Amount}" },
              "other": { "is": "claimed" }
            }
          }
        },
        {
          "name": "Paid in another currency",
          "if": [{ "value": "{Currency}", "blank": false }, { "value": "{Currency}", "is": "{Native Currency}", "not": true }],
          "then": {
            "lines": {
              "own": { "exchanged": true },
              "other": { "asset": { "currency": "{Currency}" }, "amount": "-{Amount}", "exchanged": true }
            }
          }
        },
        {
          "name": "Anyone but a top-up",
          "if": [{ "value": "{Transaction Description}", "matches": "^(?:[A-Z]{3,5} Deposit|([A-Z]{3,5}) -> \\1)$", "not": true }],
          "then": { "lines": { "other": { "account": { "name": "{Transaction Description}" } } } }
        }
      ]
    }
    """

/**
 * Crypto.com's cash export (`fiat_transactions_record_<date>.csv`, later `cash_transactions_record_<date>.csv`), on the account
 * "Crypto.com Cash". The kind says which way money moved, not the sign: a top-up of the card is positive but leaves the cash
 * for "Crypto.com Card". A bank deposit or withdrawal never says which bank, so it is left for the bank's record to fill in.
 * A purchase (`viban_purchase`, "GBP -> TGBP") exchanges cash for a coin in the account "Crypto.com", and a sale
 * (`crypto_viban`) the other way round; the crypto export records each too, and the two are one by their time and what was
 * received. A coin is passed on as Crypto.com's own code. A file is known by its name, or by its kinds.
 */
internal const val CRYPTO_COM_CASH_CSV =
    """
    {
      "name": "Crypto.com Cash CSV",
      "institution": "Crypto.com",
      "recognise": {
        "kind": "csv",
        $CRYPTO_COM_COLUMNS,
        "if": [
          { "value": "{@file}", "matches": "^(?:card|crypto)_transactions_record_", "not": true },
          { "value": ["{Transaction Kind}", "{@file}"], "matches": "^(?:viban_|crypto_viban$|(?:fiat|cash)_transactions_record_)" }
        ]
      },
      "rules": [
        {
          "then": {
            "time": $CRYPTO_COM_TIME,
            "description": "{Transaction Description}",
            "identifiers": { "Crypto.com cash row": "{Timestamp (UTC)} {Transaction Kind} {Currency} {Amount}" },
            "attributes": { "Crypto.com kind": "{Transaction Kind}", "Transaction hash": "{Transaction Hash}", "Worth in USD": "{Native Amount (in USD)}" }
          }
        },
        {
          "name": "A purchase",
          "if": [{ "value": "{Transaction Kind}", "is": "viban_purchase" }],
          "then": {
            "identifiers": { $CRYPTO_COM_CONVERSION },
            "lines": {
              "own": { "is": "own", "account": { "name": "Crypto.com Cash" }, "asset": { "currency": "{Currency}" }, "amount": "-{Amount}", "exchanged": true },
              "bought": { "is": "claimed", "account": { "name": "Crypto.com" }, "asset": { "ids": { "Crypto.com asset code": "{To Currency}" } },
                          "amount": "{To Amount}", "exchanged": true }
            }
          }
        },
        {
          "name": "A sale",
          "if": [{ "value": "{Transaction Kind}", "is": "crypto_viban" }],
          "then": {
            "identifiers": { $CRYPTO_COM_CONVERSION },
            "lines": {
              "sold": { "is": "claimed", "account": { "name": "Crypto.com" }, "asset": { "ids": { "Crypto.com asset code": "{Currency}" } },
                        "amount": "-{Amount}", "exchanged": true },
              "own": { "is": "own", "account": { "name": "Crypto.com Cash" }, "asset": { "currency": "{To Currency}" }, "amount": "{To Amount}", "exchanged": true }
            }
          }
        },
        {
          "name": "A top-up of the card",
          "if": [{ "value": "{Transaction Kind}", "is": "viban_card_top_up" }],
          "then": {
            "lines": {
              "own": { "is": "own", "account": { "name": "Crypto.com Cash" }, "asset": { "currency": "{Currency}" }, "amount": "-{Amount}" },
              "other": { "is": "claimed", "account": { "name": "Crypto.com Card" }, "amount": "{Amount}" }
            }
          }
        },
        {
          "name": "A bank deposit or withdrawal says nothing of the bank",
          "if": [{ "value": "{Transaction Kind}", "is": ["viban_deposit", "viban_withdrawal"] }],
          "then": { "lines": { "other": { "is": "claimed" } } }
        },
        {
          "then": {
            "lines": { "own": { "is": "own", "account": { "name": "Crypto.com Cash" }, "asset": { "currency": "{Currency}" }, "amount": "{Amount}" } }
          }
        },
        {
          "name": "Anyone else",
          "if": [{ "value": "{Transaction Kind}", "is": ["viban_purchase", "crypto_viban", "viban_deposit", "viban_withdrawal"], "not": true }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "{Transaction Description}" } } } }
        }
      ]
    }
    """

/**
 * Crypto.com's crypto export (`crypto_transactions_record_<date>.csv`). Every coin is in the one account "Crypto.com", passed
 * on as Crypto.com's own code, and the amount is signed. A row giving a `To Currency` other than its own exchanges one for the
 * other there, except a purchase with cash (`viban_purchase`) and a sale for it (`crypto_viban_exchange`), whose cash side is
 * on "Crypto.com Cash": the cash export records those too, and the two are one by their time and what was received. A
 * conversion of small balances ("Convert Dust") or of a coin into its successor ("Balance Conversion") is a row for each coin,
 * all within a few seconds, and is one exchange. A lockup of CRO, a lock in a Supercharger and a staking reward come twice in
 * the same second, as `CRO Lockup` and `CRO Stake` (or `Supercharger Lockup` and `Supercharger Stake`): the second is skipped. Money
 * between the app and Crypto.com's exchange is with "Crypto.com Exchange"; anyone else is named by the description.
 */
internal const val CRYPTO_COM_CRYPTO_CSV =
    """
    {
      "name": "Crypto.com Crypto CSV",
      "institution": "Crypto.com",
      "recognise": {
        "kind": "csv",
        $CRYPTO_COM_COLUMNS,
        "if": [{ "value": "{@file}", "matches": "^crypto_transactions_record_" }]
      },
      "rules": [
        {
          "name": "A lockup's second name",
          "if": [{ "value": "{Transaction Description}", "matches": "^(?:CRO|Supercharger) Stake\\b" }],
          "then": { "skip": "The same as its Lockup row, in the same second" }
        },
        {
          "then": {
            "time": $CRYPTO_COM_TIME,
            "description": "{Transaction Description}",
            "identifiers": { "Crypto.com crypto row": "{Timestamp (UTC)} {Transaction Kind} {Currency} {Amount}" },
            "attributes": {
              "Crypto.com kind": "{Transaction Kind}", "Transaction hash": "{Transaction Hash}", "Worth": "{Native Amount}",
              "Worth currency": "{Native Currency}", "Worth in USD": "{Native Amount (in USD)}"
            }
          }
        },
        {
          "name": "A conversion of several coins",
          "if": [{ "value": "{Transaction Kind}", "matches": "^(?:dust_conversion|crypto_wallet_swap)_(?:debited|credited)$" }],
          "then": {
            "record": {
              "key": { "read": "{Transaction Kind}", "cases": [{ "matches": "^(dust_conversion|crypto_wallet_swap)_", "gives": "$1" }] },
              "within": 5
            },
            "lines": { "own": { "exchanged": true } }
          }
        },
        {
          "name": "A purchase with cash",
          "if": [{ "value": "{Transaction Kind}", "is": "viban_purchase" }],
          "then": {
            "identifiers": { $CRYPTO_COM_CONVERSION },
            "lines": {
              "own": { "is": "own", "account": { "name": "Crypto.com" }, "asset": { "ids": { "Crypto.com asset code": "{To Currency}" } },
                      "amount": "{To Amount}", "exchanged": true },
              "paid": { "is": "claimed", "account": { "name": "Crypto.com Cash" }, "asset": { "currency": "{Currency}" }, "amount": "{Amount}", "exchanged": true }
            }
          }
        },
        {
          "name": "A sale for cash",
          "if": [{ "value": "{Transaction Kind}", "is": "crypto_viban_exchange" }],
          "then": {
            "identifiers": { $CRYPTO_COM_CONVERSION },
            "lines": {
              "own": { "exchanged": true },
              "to": { "is": "claimed", "account": { "name": "Crypto.com Cash" }, "asset": { "currency": "{To Currency}" }, "amount": "{To Amount}", "exchanged": true }
            }
          }
        },
        {
          "name": "An exchange of one coin for another",
          "if": [{ "value": "{Transaction Kind}", "is": ["viban_purchase", "crypto_viban_exchange"], "not": true },
                 { "value": "{To Currency}", "blank": false }, { "value": "{To Currency}", "is": "{Currency}", "not": true }],
          "then": {
            "lines": {
              "own": { "exchanged": true },
              "to": { "is": "own", "account": { "name": "Crypto.com" }, "asset": { "ids": { "Crypto.com asset code": "{To Currency}" } },
                      "amount": "{To Amount}", "exchanged": true }
            }
          }
        },
        {
          "name": "Between the app and the exchange",
          "if": [{ "value": "{Transaction Description}", "matches": "App wallet" }],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Crypto.com Exchange" } } } }
        },
        {
          "then": {
            "lines": {
              "own": { "is": "own", "account": { "name": "Crypto.com" }, "asset": { "ids": { "Crypto.com asset code": "{Currency}" } }, "amount": "{Amount}" }
            }
          }
        },
        {
          "name": "Anyone else",
          "if": [
            { "value": "{Transaction Kind}", "matches": "^(?:dust_conversion|crypto_wallet_swap)_(?:debited|credited)$", "not": true },
            { "value": "{To Currency}|{Currency}", "matches": "^(.+)\\|(?!\\1$)", "not": true }
          ],
          "then": { "lines": { "other": { "is": "claimed", "account": { "name": "{Transaction Description}" } } } }
        }
      ]
    }
    """

/**
 * Crypto.com's older card statement, a workbook (`Card Transaction History.xlsx`), whose `Amount Processed` is signed and in
 * the card's currency, which the workbook never names: it is pounds. A merchant paid in another currency (`Currency`,
 * `Amount Requested`) is paid in that, and the card exchanged its own for it. The merchant is the card acceptor name without
 * the city and country padded after it, so a payment through Curve stays `CRV*<merchant>`, as Curve gives it. A row with no
 * card acceptor, or one that is only a country, and a load from outside (`LdExtDbCr`), is a top-up, which never says from where. A row
 * of nothing, a card checked for £0, moves nothing. Times are UTC. A row has no identifier: payments settled together share
 * their time and the balance after all of them, so two of one amount look alike.
 */
internal const val CRYPTO_COM_CARD_EXCEL =
    """
    {
      "name": "Crypto.com Card Excel",
      "institution": "Crypto.com",
      "recognise": {
        "kind": "excel",
        "sheet": "Sheet1",
        "columns": [
          "Transaction Date", "Transaction Time", "Service Abbreviation", "Card Acceptor Name", "Description", "Merchant Category Code",
          "Amount Processed", "Available Balance", "Currency", "Amount Requested"
        ],
        "if": [{ "value": "{@file}", "matches": "Card Transaction History" }]
      },
      "rules": [
        {
          "name": "Nothing moved",
          "if": [{ "value": "{Amount Processed}", "sign": "+", "not": true }, { "value": "{Amount Processed}", "sign": "-", "not": true }],
          "then": { "skip": "Moves nothing" }
        },
        {
          "then": {
            "time": { "read": "{Transaction Date} {Transaction Time}", "formats": ["MM/dd/yyyy HH:mm:ss", "yyyy-MM-dd HH:mm:ss"], "zone": "UTC" },
            "description": [
              { "read": "{Card Acceptor Name}", "cases": [{ "matches": "^\\s*(\\S.*?)(?:\\s{2,}.*)?$", "gives": "$1" }] },
              "{Description}"
            ],
            "attributes": { "Service": "{Service Abbreviation}", "Merchant category code": "{Merchant Category Code}" },
            "lines": {
              "own": { "is": "own", "account": { "name": "Crypto.com Card" }, "asset": { "currency": "GBP" }, "amount": "{Amount Processed}" },
              "other": { "is": "claimed" }
            }
          }
        },
        {
          "name": "Paid in another currency",
          "if": [{ "value": "{Currency}", "blank": false }, { "value": "{Currency}", "is": "GBP", "not": true }],
          "then": {
            "lines": {
              "own": { "exchanged": true },
              "other": { "asset": { "currency": "{Currency}" }, "amount": "-{Amount Requested}", "exchanged": true }
            }
          }
        },
        {
          "name": "A merchant",
          "if": [
            { "value": "{Card Acceptor Name}", "blank": false },
            { "value": "{Card Acceptor Name}", "matches": "^\\s*[A-Z]{3}\\s*$", "not": true },
            { "value": "{Service Abbreviation}", "is": "LdExtDbCr", "not": true }
          ],
          "then": {
            "lines": {
              "other": {
                "account": { "name": { "read": "{Card Acceptor Name}", "cases": [{ "matches": "^\\s*(\\S.*?)(?:\\s{2,}.*)?$", "gives": "$1" }] } }
              }
            }
          }
        }
      ]
    }
    """

/**
 * Crypto.com's exchange, whose requests are JSON bodies signed with the key's secret: the method, an id, the key, the
 * parameters sorted by name and the nonce. Everything is in one account, `Crypto.com Exchange`. A trade buys or sells its
 * pair's first asset for the second, at the price it gives, and its fee comes off in either. Trades and orders go back the
 * six months the exchange keeps, seven days at a time; deposits and withdrawals six years, ninety days at a time. A deposit
 * from the app, or a withdrawal to it, is between this account and `Crypto.com`, where the app's export has the other side:
 * the exchange calls it internal, or, before it did, names no network for it. A blockchain address is an account of its own,
 * named by its network.
 */
internal const val CRYPTO_COM_EXCHANGE_API =
    """
    {
      "name": "Crypto.com Exchange",
      "institution": "Crypto.com",
      "api": {
        "url": "https://api.crypto.com/exchange/v1",
        "json": { "params": "params" },
        "connect": {
          "page": "https://exchange.crypto.com/settings/api-management",
          "steps": ["Open the Crypto.com Exchange management page and sign in.",
                    "Create an API key that can only read: don't let it withdraw or trade.",
                    "Paste its API key and its secret key below."]
        },
        "auth": {
          "sign": {
            "algorithm": "hmac-sha256",
            "message": ["{@name}{@nonce}{@key}{@params}{@nonce}"],
            "put": [{ "form": "id", "value": "{@nonce}" }, { "form": "method", "value": "{@name}" },
                    { "form": "api_key", "value": "{@key}" }, { "form": "nonce", "value": "{@nonce}" }],
            "signature": { "form": "sig" }
          }
        }
      },
      "requests": [
        {
          "name": "private/get-trades",
          "path": "/private/get-trades",
          "method": "POST",
          "items": "result.data",
          "ok": [{ "value": "{code}", "is": "0" }],
          "window": { "from": "start_time", "to": "end_time", "days": 7, "goBack": 180, "format": "milliseconds" },
          "rules": [
            {
              "then": {
                "time": { "read": "{create_time}", "formats": ["milliseconds"] },
                "description": "{side} {instrument_name}",
                "identifiers": { "Crypto.com trade id": "{trade_id}" },
                "fillOf": { "Crypto.com order number": "{order_id}" },
                "lines": {
                  "base": { "is": "own", "account": { "name": "Crypto.com Exchange" }, "exchanged": true,
                            "asset": { "ids": { "Crypto.com asset code": { "read": "{instrument_name}", "cases": [{ "matches": "^([^_]+)_", "gives": "$1" }] } } } },
                  "quote": { "is": "own", "account": { "name": "Crypto.com Exchange" }, "exchanged": true,
                             "asset": { "ids": { "Crypto.com asset code": { "read": "{instrument_name}", "cases": [{ "matches": "_([^_]+)$", "gives": "$1" }] } } } }
                }
              }
            },
            {
              "name": "A purchase paying its fee in what it buys",
              "if": [{ "value": "{side}", "matches": "(?i)^buy$" }, { "value": "{instrument_name} {fee_instrument_name}", "matches": "^([^_]+)_\\S+ \\1$" }],
              "then": { "lines": { "base": { "amount": { "sum": ["{traded_quantity}", $CRYPTO_COM_FEE_PAID] } } } }
            },
            {
              "name": "A purchase paying its fee in what it pays with",
              "if": [{ "value": "{side}", "matches": "(?i)^buy$" }, { "value": "{instrument_name} {fee_instrument_name}", "matches": "^[^_]+_(\\S+) \\1$" }],
              "then": { "lines": { "quote": { "amount": { "sum": [{ "product": ["-{traded_quantity}", "{traded_price}"] }, $CRYPTO_COM_FEE_PAID] } } } }
            },
            {
              "name": "A sale paying its fee in what it sells",
              "if": [{ "value": "{side}", "matches": "(?i)^sell$" }, { "value": "{instrument_name} {fee_instrument_name}", "matches": "^([^_]+)_\\S+ \\1$" }],
              "then": { "lines": { "base": { "amount": { "sum": ["-{traded_quantity}", $CRYPTO_COM_FEE_PAID] } } } }
            },
            {
              "name": "A sale paying its fee in what it receives",
              "if": [{ "value": "{side}", "matches": "(?i)^sell$" }, { "value": "{instrument_name} {fee_instrument_name}", "matches": "^[^_]+_(\\S+) \\1$" }],
              "then": { "lines": { "quote": { "amount": { "sum": [{ "product": ["{traded_quantity}", "{traded_price}"] }, $CRYPTO_COM_FEE_PAID] } } } }
            },
            {
              "name": "A purchase",
              "if": [{ "value": "{side}", "matches": "(?i)^buy$" }],
              "then": { "lines": { "base": { "amount": "{traded_quantity}" }, "quote": { "amount": { "product": ["-{traded_quantity}", "{traded_price}"] } } } }
            },
            {
              "name": "A sale",
              "then": { "lines": { "base": { "amount": "-{traded_quantity}" }, "quote": { "amount": { "product": ["{traded_quantity}", "{traded_price}"] } } } }
            },
            {
              "name": "The exchange's fee, whichever way it signs it",
              "if": [{ "value": "{fees}", "matches": "^-?[0.]*$", "not": true }],
              "then": {
                "lines": {
                  "fee": { "is": "fee", "feeOf": "base", "asset": { "ids": { "Crypto.com asset code": "{fee_instrument_name}" } },
                           "amount": { "read": "{fees}", "cases": [{ "matches": "^-?(.+)$", "gives": "$1" }] } }
                }
              }
            }
          ]
        },
        {
          "name": "private/get-order-history",
          "path": "/private/get-order-history",
          "method": "POST",
          "items": "result.data",
          "ok": [{ "value": "{code}", "is": "0" }],
          "window": { "from": "start_time", "to": "end_time", "days": 7, "goBack": 180, "format": "milliseconds" },
          "rules": [
            {
              "then": {
                "attributes": { "Order type": "{order_type}", "Time in force": "{time_in_force}", "Client order id": "{client_oid}",
                                "Average price": "{avg_price}" },
                "order": {
                  "number": { "Crypto.com order number": "{order_id}" },
                  "account": { "name": "Crypto.com Exchange" },
                  "placed": { "read": "{create_time}", "formats": ["milliseconds"] },
                  "side": { "read": "{side}", "cases": [{ "matches": "(?i)^buy$", "gives": "buy" }, { "matches": "(?i)^sell$", "gives": "sell" }] },
                  "asset": { "ids": { "Crypto.com asset code": { "read": "{instrument_name}", "cases": [{ "matches": "^([^_]+)_", "gives": "$1" }] } } },
                  "against": { "ids": { "Crypto.com asset code": { "read": "{instrument_name}", "cases": [{ "matches": "_([^_]+)$", "gives": "$1" }] } } },
                  "state": { "read": "{status}", "cases": [
                    { "matches": "^(NEW|PENDING|ACTIVE)$", "gives": "open" }, { "matches": "^FILLED$", "gives": "filled" },
                    { "matches": "^REJECTED$", "gives": "rejected" }, { "matches": "^(CANCELED|EXPIRED)$", "gives": "cancelled" }] },
                  "quantity": "{quantity}",
                  "limit": "{limit_price}"
                }
              }
            }
          ]
        },
        {
          "name": "private/get-deposit-history",
          "path": "/private/get-deposit-history",
          "method": "POST",
          "items": "result.deposit_list",
          "ok": [{ "value": "{code}", "is": "0" }],
          "window": { "from": "start_ts", "to": "end_ts", "days": 90, "goBack": 2190, "format": "milliseconds" },
          "rules": [
            {
              "then": {
                "time": { "read": "{create_time}", "formats": ["milliseconds"] },
                "description": "Deposit of {currency}",
                "identifiers": { "Crypto.com deposit id": "{id}", "Blockchain transaction": "{txid}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Crypto.com Exchange" }, "asset": { "ids": { "Crypto.com asset code": "{currency}" } },
                           "amount": "{amount}" }
                }
              }
            },
            {
              "name": "From the app",
              "if": [{ "value": "{address}", "is": "INTERNAL_DEPOSIT" }],
              "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Crypto.com" } } } }
            },
            {
              "name": "From the app, from before the exchange named it",
              "if": [{ "value": "{network_id}", "blank": true }],
              "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Crypto.com" } } } }
            },
            {
              "name": "From a blockchain address",
              "then": { "lines": { "other": { "is": "claimed", "account": { "name": ["{network_id}:{source_address}", "{source_address}"] } } } }
            }
          ]
        },
        {
          "name": "private/get-withdrawal-history",
          "path": "/private/get-withdrawal-history",
          "method": "POST",
          "items": "result.withdrawal_list",
          "ok": [{ "value": "{code}", "is": "0" }],
          "window": { "from": "start_ts", "to": "end_ts", "days": 90, "goBack": 2190, "format": "milliseconds" },
          "rules": [
            {
              "then": {
                "time": { "read": "{create_time}", "formats": ["milliseconds"] },
                "description": "Withdrawal of {currency}",
                "identifiers": { "Crypto.com withdrawal id": "{id}", "Blockchain transaction": "{txid}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Crypto.com Exchange" }, "asset": { "ids": { "Crypto.com asset code": "{currency}" } },
                           "amount": "-{amount}" }
                }
              }
            },
            {
              "name": "To the app",
              "if": [{ "value": "{address}", "is": "INTERNAL_WITHDRAWAL" }],
              "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Crypto.com" } } } }
            },
            {
              "name": "To the app, from before the exchange named it",
              "if": [{ "value": "{network_id}", "blank": true }],
              "then": { "lines": { "other": { "is": "claimed", "account": { "name": "Crypto.com" } } } }
            },
            {
              "name": "To a blockchain address",
              "then": { "lines": { "other": { "is": "claimed", "account": { "name": ["{network_id}:{address}", "{address}"] } } } }
            }
          ]
        }
      ]
    }
    """
