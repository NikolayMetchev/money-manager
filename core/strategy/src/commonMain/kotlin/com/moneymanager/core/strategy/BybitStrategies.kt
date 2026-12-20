@file:Suppress("MagicNumber") // The provider's window lengths and page limits are part of its API.

package com.moneymanager.core.strategy

private fun bybitAsset(field: String) = """{ "ids": { "Bybit asset code": "{$field}" } }"""

private fun bybitCsv(
    name: String,
    columns: String,
    time: String,
    amount: String,
    coin: String,
    internal: String,
    rules: String,
    target: String,
) = """
    {
      "name": "Bybit $name CSV",
      "institution": "Bybit",
      "recognise": {
        "kind": "csv",
        "columns": $columns,
        "if": [{ "value": "{Uid}", "matches": "^\\s*\\d+\\s*$" }]
      },
      "rules": [
        { "if": [{ "value": "{Type}", "matches": "$internal" }], "then": { "skip": "Movement between Bybit wallets" } },
        { "if": [{ "value": "{$amount}", "matches": "^[+-]?0+(?:\\.0+)?$" }], "then": { "skip": "Moves nothing" } },
        {
          "then": {
            "time": { "read": "{$time}", "formats": ["yyyy-MM-dd HH:mm:ss"], "zone": "UTC" },
            "description": ["{Type}", "Convert"],
            "attributes": { "Bybit UID": "{Uid}", "Bybit type": "{Type}" },
            "lines": {
              "own": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset(coin)}, "amount": "{$amount}" }
            }
          }
        },
        $rules
        {
          "if": [{ "value": "{Type}", "matches": "$target" }],
          "then": { "lines": { "other": { "is": "claimed" } } }
        }
      ]
    }
    """

internal val BYBIT_SPOT_CSV =
    bybitCsv(
        "Spot",
        """["Uid", "Type", "Coin", "Amount", "Wallet Balance", "Time(UTC)"]""",
        "Time(UTC)",
        "Amount",
        "Coin",
        "^internalAccountTransfer",
        """
        {
          "if": [{ "value": "{Type}", "is": "tradingFee" }],
          "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": "-{Amount}" } } }
        },
        {
          "if": [{ "value": "{Type}", "blank": true }],
          "then": { "record": { "key": "trade", "within": 1 }, "lines": { "own": { "exchanged": true } } }
        },
        {
          "if": [{ "value": "{Type}", "matches": "^(?:trade|tradingFee)$" }],
          "then": { "record": { "key": "trade", "within": 1 }, "lines": { "own": { "exchanged": true } } }
        },
        """,
        "^user(?:Deposit|Withdraw).*",
    )

internal val BYBIT_FUNDING_CSV =
    bybitCsv(
        "Funding",
        """["Uid", "Date & Time(UTC)", "Coin", "QTY", "Type", "Account Balance", "Description"]""",
        "Date & Time(UTC)",
        "QTY",
        "Coin",
        "^Transfer (?:in|out)$",
        """
        { "then": { "attributes": { "Bybit description": "{Description}" } } },
        {
          "if": [{ "value": "{Type}", "is": "Withdraw" }],
          "then": { "gaps": [{ "name": "Withdrawal fee", "kind": "part" }] }
        },
        """,
        "^(?:Deposit|Withdraw)$",
    )

internal val BYBIT_UNIFIED_CSV =
    bybitCsv(
        "Unified",
        """["Uid", "Currency", "Contract", "Type", "Direction", "Quantity", "Position", "Filled Price", "Funding", "Fee Paid",
              "Cash Flow", "Change", "Wallet Balance", "Action", "Time(UTC)"]""",
        "Time(UTC)",
        "Change",
        "Currency",
        "^TRANSFER_(?:IN|OUT)$",
        """
        { "then": { "attributes": { "Bybit contract": "{Contract}" },
                    "lines": { "other": { "is": "claimed", "account": { "name": "Bybit Derivatives" } } } } },
        """,
        "a^",
    )

private fun bybitWindow(
    days: Int,
    size: Int,
    goBack: Int,
) = """
          "window": { "from": "startTime", "to": "endTime", "days": $days, "goBack": $goBack, "format": "milliseconds",
                      "skip": [{ "value": "{retMsg}", "matches": "(?i)cannot exceed|out of range|range is too large|time range too large" }] },
          "paging": { "kind": "token", "send": "cursor", "read": "{result.nextPageCursor}", "decode": true, "size": $size, "sizeParameter": "limit" },
        """

private fun bybitTime(
    field: String,
    format: String = "milliseconds",
) = """{ "read": "{$field}", "formats": ["$format"] }"""

private fun bybitTransfer(
    name: String,
    path: String,
    status: String,
    field: String,
    time: String,
    format: String,
    withdrawal: Boolean,
) = """
        {
          "name": "$name",
          "path": "$path",
          "items": "result.rows",
          ${bybitWindow(30, 50, 2190)}
          "ok": [{ "value": "{retCode}", "is": "0" }],
          "rules": [
            { "if": [{ "value": "{status}", "is": "$status", "not": true }], "then": { "skip": "Not completed" } },
            {
              "then": {
                "time": ${bybitTime(time, format)},
                "description": "$name {coin}",
                "identifiers": { "Bybit withdrawal": "{withdrawId}", "Blockchain transaction": "{txID}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("coin")},
                           "amount": ${if (withdrawal) """{ "sum": ["-{amount}", "-{withdrawFee}"] }""" else "\"{amount}\""} },
                  "other": { "is": "claimed", "account": { "name": ["{chain}:{$field}", "{$field}"] },
                             "amount": "${if (withdrawal) "" else "-"}{amount}" }
                }
              }
            }
            ${if (withdrawal) {
    """,
            { "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": "{withdrawFee}" } } } }"""
} else {
    """,
            { "if": [{ "value": "{successAt}", "is": "0" }], "then": {
                "time": { "read": "{@windowFrom}", "formats": ["milliseconds"] },
                "attributes": { "Event time range start": "{@windowFrom}", "Event time range end": "{@windowTo}" }
            } }"""
}}
          ]
        }"""

private fun bybitDerivatives(category: String) =
    """
        {
          "name": "derivatives $category",
          "path": "/v5/account/transaction-log",
          "query": { "accountType": "UNIFIED", "category": "$category" },
          "items": "result.list",
          ${bybitWindow(7, 50, 720)}
          "ok": [{ "value": "{retCode}", "is": "0" }],
          "rules": [
            { "if": [{ "value": "{type}", "is": ["TRADE", "SETTLEMENT", "DELIVERY", "LIQUIDATION", "ADL"], "not": true }],
              "then": { "skip": "Not a derivatives movement" } },
            { "if": [{ "value": "{change}", "matches": "^[+-]?0+(?:\\.0+)?$" }], "then": { "skip": "Moves nothing" } },
            { "then": {
                "time": ${bybitTime("transactionTime")},
                "description": "{type}",
                "identifiers": { "Bybit transaction": "{id}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("currency")}, "amount": "{change}" },
                  "other": { "is": "claimed", "account": { "name": "Bybit Derivatives" } }
                }
            } }
          ]
        }"""

internal val BYBIT_API = """
    {
      "name": "Bybit",
      "institution": "Bybit",
      "api": {
        "url": "https://api.bybit.com",
        "connect": { "page": "https://www.bybit.com/app/user/api-management",
                     "steps": ["Create a system-generated read-only API key.", "Paste the key and secret below."] },
        "headers": { "X-BAPI-RECV-WINDOW": "20000" },
        "pace": { "every": 250 },
        "auth": {
          "sign": {
            "algorithm": "hmac-sha256",
            "serverTime": { "path": "/v5/market/time", "read": { "read": "{time}", "formats": ["milliseconds"] } },
            "message": ["{@millis}", "{@key}", "20000", "{@query}"],
            "put": [{ "header": "X-BAPI-API-KEY", "value": "{@key}" }, { "header": "X-BAPI-TIMESTAMP", "value": "{@millis}" }],
            "signature": { "header": "X-BAPI-SIGN" }
          }
        }
      },
      "requests": [
        ${bybitTransfer("deposits", "/v5/asset/deposit/query-record", "3", "fromAddress", "successAt", "milliseconds", false)},
        ${bybitTransfer("withdrawals", "/v5/asset/withdraw/query-record", "success", "toAddress", "createTime", "milliseconds", true)},
        ${bybitTransfer("internal deposits", "/v5/asset/deposit/query-internal-record", "2", "address", "createdTime", "seconds", false)},
        {
          "name": "spot",
          "path": "/v5/execution/list",
          "query": { "category": "spot" },
          "items": "result.list",
          ${bybitWindow(7, 100, 720)}
          "ok": [{ "value": "{retCode}", "is": "0" }],
          "rules": [
            { "if": [{ "value": "{execType}", "is": "Trade", "not": true }], "then": { "skip": "Not a trade" } },
            {
              "then": {
                "set": {
                  "base": { "read": "{symbol}", "cases": [{ "matches": "^(.+?)(USDT|USDC|USDE|BRL|BRZ|BTC|DAI|ETH|EUR|GBP|MNT|PLN|TRY)$", "gives": "$1" }] },
                  "quote": { "read": "{symbol}", "cases": [{ "matches": "^(.+?)(USDT|USDC|USDE|BRL|BRZ|BTC|DAI|ETH|EUR|GBP|MNT|PLN|TRY)$", "gives": "$2" }] }
                }
              }
            },
            { "if": [{ "value": "{side}", "is": "Buy" }],
              "then": { "set": { "baseAmount": "{execQty}", "quoteAmount": "-{execValue}" } } },
            { "if": [{ "value": "{side}", "is": "Sell" }],
              "then": { "set": { "baseAmount": "-{execQty}", "quoteAmount": "{execValue}" } } },
            {
              "if": [{ "value": "{feeCurrency}", "is": "{base}" }],
              "then": { "lines": { "base": { "amount": { "sum": ["{baseAmount}", "-{execFee}"] } },
                                    "fee": { "is": "fee", "feeOf": "base", "asset": ${bybitAsset("base")}, "amount": "{execFee}" } } }
            },
            {
              "if": [{ "value": "{feeCurrency}", "is": "{quote}" }],
              "then": { "lines": { "quote": { "amount": { "sum": ["{quoteAmount}", "-{execFee}"] } },
                                    "fee": { "is": "fee", "feeOf": "quote", "asset": ${bybitAsset("quote")}, "amount": "{execFee}" } } }
            },
            {
              "if": [{ "value": "{feeCurrency}", "blank": false }, { "value": "{feeCurrency}", "is": ["{base}", "{quote}"], "not": true },
                     { "value": "{execFee}", "sign": "+" }],
              "then": { "lines": {
                "feeDebit": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("feeCurrency")}, "amount": "-{execFee}", "exchanged": true },
                "fee": { "is": "fee", "feeOf": "feeDebit", "asset": ${bybitAsset("feeCurrency")}, "amount": "{execFee}" }
              } }
            },
            {
              "then": {
                "time": ${bybitTime("execTime")},
                "description": "{symbol}",
                "identifiers": { "Bybit execution": "{execId}" },
                "fillOf": { "Bybit order": "{orderId}" },
                "lines": {
                  "base": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("base")}, "amount": "{baseAmount}", "exchanged": true },
                  "quote": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("quote")}, "amount": "{quoteAmount}", "exchanged": true }
                }
              }
            }
          ]
        },
        {
          "name": "conversions",
          "path": "/v5/asset/exchange/query-convert-history",
          "items": "result.list",
          "paging": { "kind": "offset", "send": "index", "pages": true, "size": 100, "sizeParameter": "limit" },
          "ok": [{ "value": "{retCode}", "is": "0" }],
          "rules": [
            { "if": [{ "value": "{exchangeStatus}", "is": "success", "not": true }], "then": { "skip": "Not completed" } },
            { "then": {
                "time": ${bybitTime("createdAt")},
                "description": "Convert {fromCoin}/{toCoin}",
                "identifiers": { "Bybit conversion": "{exchangeTxId}" },
                "lines": {
                  "from": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("fromCoin")}, "amount": "-{fromAmount}", "exchanged": true },
                  "to": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("toCoin")}, "amount": "{toAmount}", "exchanged": true }
                }
            } }
          ]
        },
        {
          "name": "earn orders",
          "path": "/v5/earn/order",
          "query": { "category": "FlexibleSaving" },
          "items": "result.list",
          ${bybitWindow(7, 100, 720)}
          "ok": [{ "value": "{retCode}", "is": "0" }],
          "rules": [
            { "if": [{ "value": "{status}", "is": "Success", "not": true }], "then": { "skip": "Not completed" } },
            { "if": [{ "value": "{orderType}", "is": "Redeem" }], "then": { "lines": { "own": { "amount": "{orderValue}" } } } },
            { "then": {
                "time": ${bybitTime("createdAt")},
                "description": "{orderType}",
                "identifiers": { "Bybit earn order": "{orderId}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("coin")}, "amount": "-{orderValue}" },
                  "other": { "is": "claimed", "account": { "name": "Bybit Earn" } }
                }
            } }
          ]
        },
        {
          "name": "earn rewards",
          "path": "/v5/earn/yield",
          "query": { "category": "FlexibleSaving" },
          "items": "result.list",
          ${bybitWindow(7, 100, 720)}
          "ok": [{ "value": "{retCode}", "is": "0" }],
          "rules": [
            { "if": [{ "value": "{status}", "is": "Success", "not": true }], "then": { "skip": "Not completed" } },
            { "then": {
                "time": ${bybitTime("createdAt")},
                "description": "Earn reward",
                "lines": {
                  "own": { "is": "own", "account": { "name": "Bybit" }, "asset": ${bybitAsset("coin")}, "amount": "{amount}" },
                  "other": { "is": "claimed", "account": { "name": "Bybit Earn Rewards" } }
                }
            } }
          ]
        },
        ${bybitDerivatives("linear")},
        ${bybitDerivatives("inverse")}
      ]
    }
    """
