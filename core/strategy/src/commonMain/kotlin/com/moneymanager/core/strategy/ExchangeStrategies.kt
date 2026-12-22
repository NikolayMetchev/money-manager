package com.moneymanager.core.strategy

private fun exchangeAsset(
    provider: String,
    field: String,
) = """{ "ids": { "$provider asset code": "{$field}" } }"""

private fun krakenCode(field: String) =
    """
    { "read": "{$field}", "cases": [
        { "matches": "^X?XBT(?:\\.[FSM])?$", "gives": "BTC" },
        { "matches": "^X(ETH|LTC|XRP|XMR|ETC|ZEC)(?:\\.[FSM])?$", "gives": "$1" },
        { "matches": "^Z(USD|EUR|GBP|CAD|JPY|CHF|AUD)$", "gives": "$1" },
        { "matches": "^(.+?)\\.[FSM]$", "gives": "$1" },
        { "matches": "^(.+)$", "gives": "$1" }
    ] }
    """

private fun krakenAsset(field: String) = """{ "ids": { "Kraken asset code": ${krakenCode(field)} } }"""

private const val KRAKEN_HISTORY =
    """
    "method": "POST",
    "window": { "from": "start", "to": "end", "days": 90, "goBack": 5000, "format": "seconds" },
    "paging": { "kind": "offset", "send": "ofs", "size": 50 },
    "ok": [{ "value": "{error[*]}", "blank": true }]
    """

internal val KRAKEN_API =
    """
    {
      "name": "Kraken",
      "institution": "Kraken",
      "api": {
        "url": "https://api.kraken.com",
        "formParameters": true,
        "pace": { "every": 6200, "tries": 6 },
        "connect": { "page": "https://pro.kraken.com/app/settings/api", "steps": ["Create a read-only key with query funds, trade and ledger permissions."] },
        "auth": { "sign": {
          "algorithm": "hmac-sha512", "secretIs": "base64", "encoding": "base64",
          "message": ["{@path}", { "sha256": ["{@nonce}", "{@body}"] }],
          "put": [{ "header": "API-Key", "value": "{@key}" }, { "form": "nonce", "value": "{@nonce}" }],
          "signature": { "header": "API-Sign" }
        } }
      },
      "requests": [
        { "name": "deposit status", "path": "/0/private/DepositStatus", "method": "POST", "items": "result",
          "ok": [{ "value": "{error[*]}", "blank": true }] },
        { "name": "withdrawal status", "path": "/0/private/WithdrawStatus", "method": "POST", "items": "result",
          "ok": [{ "value": "{error[*]}", "blank": true }] },
        {
          "name": "ledger", "path": "/0/private/Ledgers", "items": "result.ledger[*]",
          $KRAKEN_HISTORY,
          "rules": [
            { "then": {
                "time": { "read": "{time}", "formats": ["seconds"] },
                "description": ["{type} {asset}", "Kraken ledger {asset}"],
                "attributes": { "Kraken reported asset": "{asset}" },
                "identifiers": { "Kraken ledger": "{@key}", "Blockchain transaction": ["{@deposit status[refid=refid].txid}", "{@withdrawal status[refid=refid].txid}"] },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Kraken" }, "asset": ${krakenAsset("asset")},
                           "amount": { "sum": ["{amount}", ["-{fee}", "0"]] } }
                }
            } },
            { "if": [{ "value": "{type}", "is": "trade", "not": true }], "then": { "lines": {
                "other": { "is": "claimed", "account": { "name": ["{@deposit status[refid=refid].info}", "{@withdrawal status[refid=refid].info}"] } }
            } } },
            { "name": "A fee, or one given back with a withdrawal that failed", "if": [{ "value": "{fee}", "matches": "[1-9]" }], "then": { "lines": {
                "fee": { "is": "fee", "feeOf": "own", "amount": "{fee}" }
            } } },
            { "if": [{ "value": "{asset}", "matches": "^[^.]+$" }, { "value": "{balance}", "blank": false }],
              "then": { "lines": { "balance": { "is": "balance", "account": { "name": "Kraken" }, "asset": ${krakenAsset("asset")}, "amount": "{balance}" } } } },
            { "if": [{ "value": "{type}", "is": "trade" }], "then": {
                "record": "{refid}", "lines": { "own": { "exchanged": true } }
            } }
          ]
        },
        {
          "name": "trades", "path": "/0/private/TradesHistory", "items": "result.trades[*]",
          $KRAKEN_HISTORY,
          "rules": [
            { "if": [{ "value": "{@key}", "is": "{@ledger[*].refid}" }], "then": { "skip": "Settled amounts are in the ledger" } },
            { "then": { "set": {
                "base": { "read": "{pair}", "cases": [{ "matches": "^(.+?)(XXBT|XETH|ZUSD|ZEUR|ZGBP|ZCAD|ZJPY|ZCHF|ZAUD|PYUSD|USDT|USDC|USDG|RLUSD|TUSD|EURT|DAI|XBT|BTC|ETH|USD|EUR|GBP)$", "gives": "$1" }] },
                "quote": { "read": "{pair}", "cases": [{ "matches": "^(.+?)(XXBT|XETH|ZUSD|ZEUR|ZGBP|ZCAD|ZJPY|ZCHF|ZAUD|PYUSD|USDT|USDC|USDG|RLUSD|TUSD|EURT|DAI|XBT|BTC|ETH|USD|EUR|GBP)$", "gives": "$2" }] }
            } } },
            { "if": [{ "value": "{type}", "is": "buy" }], "then": { "set": { "base amount": "{vol}", "quote amount": "-{cost}" } } },
            { "if": [{ "value": "{type}", "is": "sell" }], "then": { "set": { "base amount": "-{vol}", "quote amount": "{cost}" } } },
            { "then": {
                "time": { "read": "{time}", "formats": ["seconds"] },
                "description": "{type} {pair}",
                "identifiers": { "Kraken trade": "{@key}" },
                "fillOf": { "Kraken order": "{ordertxid}" },
                "lines": {
                  "base": { "is": "own", "account": { "name": "Kraken" }, "asset": ${krakenAsset("base")}, "amount": "{base amount}", "exchanged": true },
                  "quote": { "is": "own", "account": { "name": "Kraken" }, "asset": ${krakenAsset("quote")}, "amount": "{quote amount}", "exchanged": true }
                }
            } }
          ]
        }
      ]
    }
    """

internal val COINBASE_API =
    """
    {
      "name": "Coinbase", "institution": "Coinbase",
      "api": {
        "url": "https://api.coinbase.com",
        "pace": { "every": 400 },
        "connect": { "page": "https://portal.cdp.coinbase.com/projects/api-keys", "steps": ["Create a secret API key with View permission."] },
        "auth": { "jwt": {
            "algorithm": "detect", "header": { "kid": "{@key}", "nonce": "{@nonce}" },
            "claims": { "iss": "cdp", "sub": "{@key}", "nbf": "{@seconds}", "exp": "{@expires}", "uri": "{@method} {@host}{@path}" }
        } }
      },
      "requests": [
        { "name": "wallets", "path": "/v2/accounts", "items": "data",
          "paging": { "kind": "token", "send": "starting_after", "read": "{pagination.next_starting_after}", "size": 100, "sizeParameter": "limit" } },
        {
          "name": "transactions", "for": "wallets", "path": "/v2/accounts/{@wallets.id}/transactions", "items": "data",
          "query": { "order": "desc" },
          "paging": { "kind": "token", "send": "starting_after", "read": "{pagination.next_starting_after}", "size": 100, "sizeParameter": "limit" },
          "rules": [
            { "if": [{ "value": "{status}", "is": "completed", "not": true }], "then": { "skip": "Not completed" } },
            { "if": [{ "value": "{advanced_trade_fill.commission}", "sign": "+" }], "then": { "set": {
                "quote": { "read": "{advanced_trade_fill.product_id}", "cases": [{ "matches": "^.*-(.+)$", "gives": "$1" }] }
            } } },
            { "if": [{ "value": "{amount.currency}", "is": "{quote}" }], "then": { "set": { "commission": "{advanced_trade_fill.commission}" } } },
            { "then": {
                "time": { "read": "{created_at}", "formats": ["iso"] },
                "description": ["{details.title}", "{type}"],
                "identifiers": { "Coinbase transaction": "{id}", "Blockchain transaction": "{network.hash}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Coinbase" }, "asset": ${exchangeAsset("Coinbase","amount.currency")}, "amount": { "sum": ["{amount.amount}", ["-{commission}", "0"]] } }
                }
            } },
            { "if": [{ "value": "{type}", "is": ["trade", "buy", "sell", "retail_simple_dust", "advanced_trade_fill"] }], "then": {
                "record": ["{trade.id}", "{buy.id}", "{sell.id}", "{advanced_trade_fill.order_id}"],
                "lines": { "own": { "exchanged": true } }
            } },
            { "if": [{ "value": "{type}", "is": ["trade", "buy", "sell", "retail_simple_dust", "advanced_trade_fill"], "not": true }], "then": {
                "lines": { "other": { "is": "claimed", "account": { "name": ["{network.network_name}:{to.address}", "{to.address}"] } } }
            } },
            { "if": [{ "value": "{type}", "is": ["buy","sell"] },
                     { "value": "{native_amount.currency}", "blank": false }, { "value": "{native_amount.currency}", "is": "{amount.currency}", "not": true },
                     { "value": ["{@transactions[trade.id=trade.id].amount.currency}", "{@transactions[buy.id=buy.id].amount.currency}", "{@transactions[sell.id=sell.id].amount.currency}"],
                       "is": "{native_amount.currency}", "not": true }],
              "then": { "set": { "native amount": { "read": "{native_amount.amount}", "cases": [{ "matches": "^[+-]?(.+)$", "gives": "$1" }] } } } },
            { "if": [{ "value": "{native amount}", "blank": false }, { "value": "{amount.amount}", "sign": "+" }], "then": {
                "lines": { "funding": { "is": "claimed", "account": { "name": "Coinbase Payment Methods" },
                    "asset": ${exchangeAsset("Coinbase","native_amount.currency")}, "amount": "-{native amount}", "exchanged": true } }
            } },
            { "if": [{ "value": "{native amount}", "blank": false }, { "value": "{amount.amount}", "sign": "-" }], "then": {
                "lines": { "funding": { "is": "claimed", "account": { "name": "Coinbase Payment Methods" },
                    "asset": ${exchangeAsset("Coinbase","native_amount.currency")}, "amount": "{native amount}", "exchanged": true } }
            } },
            { "if": [{ "value": "{commission}", "sign": "+" }], "then": { "lines": {
                "fee": { "is": "fee", "feeOf": "own", "amount": "{commission}" }
            } } }
          ]
        }
      ]
    }
    """

internal val REVOLUT_X_API =
    """
    {
      "name": "Revolut X", "institution": "Revolut X",
      "api": {
        "url": "https://revx.revolut.com/api",
        "pace": { "every": 2000 },
        "connect": { "page": "https://exchange.revolut.com/account/api-keys",
          "steps": ["Generate an Ed25519 key pair. Add the public key with read-only access and supply the private key below."] },
        "auth": { "sign": {
            "algorithm": "ed25519", "encoding": "base64",
            "message": ["{@nonce}", "{@method}", "{@path}", "{@query}"],
            "put": [ { "header": "X-Revx-API-Key", "value": "{@key}" }, { "header": "X-Revx-Timestamp", "value": "{@nonce}" } ],
            "signature": { "header": "X-Revx-Signature" }
        } }
      },
      "requests": [
        {
          "name": "trades", "path": "/1.0/transactions", "items": "data",
          "query": { "types": "buy,sell" },
          "window": { "from": "start_date", "to": "end_date", "days": 30, "goBack": 1095 },
          "paging": { "kind": "token", "send": "cursor", "read": "{metadata.next_cursor}", "size": 100, "sizeParameter": "limit" },
          "rules": [
            { "if": [{ "value": "{status}", "is": ["completed","failed","reverted"], "not": true }], "then": { "skip": "Not completed" } },
            { "if": [{ "value": "{status}", "is": ["failed","reverted"] }], "then": { "void": "{status}" } },
            { "then": {
                "time": { "read": "{created_date}", "formats": ["milliseconds"] },
                "description": "{type}", "identifiers": { "Revolut X transaction": "{id}" },
                "lines": {
                  "from": { "is": "own", "account": { "name": "Revolut X" }, "asset": ${exchangeAsset("Revolut X","source.currency")}, "amount": "-{source.amount}", "exchanged": true },
                  "to": { "is": "own", "account": { "name": "Revolut X" }, "asset": ${exchangeAsset("Revolut X","destination.currency")}, "amount": "{destination.amount}", "exchanged": true }
                }
            } }
          ]
        },
        {
          "name": "movements", "path": "/1.0/transactions", "items": "data",
          "query": { "types": "receive,reward,un_stake,send,stake" },
          "window": { "from": "start_date", "to": "end_date", "days": 30, "goBack": 1095 },
          "paging": { "kind": "token", "send": "cursor", "read": "{metadata.next_cursor}", "size": 100, "sizeParameter": "limit" },
          "rules": [
            { "if": [{ "value": "{status}", "is": ["completed","failed","reverted"], "not": true }], "then": { "skip": "Not completed" } },
            { "if": [{ "value": "{status}", "is": ["failed","reverted"] }], "then": { "void": "{status}" } },
            { "if": [{ "value": "{type}", "is": ["send","stake"] },
                     { "value": "{source.account.type}", "is": "revolut_x", "not": true },
                     { "value": "{destination.account.type}", "is": "revolut_x", "not": true }], "then": { "set": {
                "amount": "-{source.amount}", "coin": "{source.currency}", "far": "{destination.account.type}"
            } } },
            { "if": [{ "value": "{type}", "is": ["receive","reward","un_stake"] },
                     { "value": "{source.account.type}", "is": "revolut_x", "not": true },
                     { "value": "{destination.account.type}", "is": "revolut_x", "not": true }], "then": { "set": {
                "amount": "{destination.amount}", "coin": "{destination.currency}", "far": "{source.account.type}"
            } } },
            { "if": [{ "value": "{destination.account.type}", "is": "revolut_x" }], "then": { "set": {
                "amount": "{destination.amount}", "coin": "{destination.currency}", "far": "{source.account.type}"
            } } },
            { "if": [{ "value": "{source.account.type}", "is": "revolut_x" }, { "value": "{destination.account.type}", "is": "revolut_x", "not": true }],
              "then": { "set": { "amount": "-{source.amount}", "coin": "{source.currency}", "far": "{destination.account.type}" } } },
            { "then": {
                "time": { "read": "{created_date}", "formats": ["milliseconds"] },
                "description": "{type}", "identifiers": { "Revolut X transaction": "{id}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Revolut X" }, "asset": ${exchangeAsset("Revolut X","coin")}, "amount": "{amount}" },
                  "other": { "is": "claimed", "account": { "name": { "read": "{far}", "cases": [{ "matches": "^revolut$", "gives": "Revolut" }] } } }
                }
            } },
            { "if": [{ "value": "{type}", "is": ["stake","un_stake"] }], "then": { "lines": { "other": { "account": { "name": "Revolut X Staking" } } } } },
            { "if": [{ "value": "{type}", "is": "reward" }], "then": { "lines": { "other": { "account": { "name": "Revolut X Staking Rewards" } } } } }
          ]
        }
      ]
    }
    """
