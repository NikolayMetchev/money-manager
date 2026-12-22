package com.moneymanager.core.strategy

/** What a Binance row or item moves in, as Binance names it: a coin, or a currency such as GBP. */
private const val BINANCE_ASSET = """{ "ids": { "Binance asset code": "{Coin}" } }"""

/** A fee as Binance signs it, either way: what goes to the fee account. */
private const val BINANCE_FEE = """{ "read": "{Change}", "cases": [{ "matches": "^-?(.+)$", "gives": "$1" }] }"""

/**
 * Binance's transaction history export: `User_ID, UTC_Time, Account, Operation, Coin, Change, Remark`, one signed row for
 * every movement of the one account "Binance". Binance names its exports with bare ids, so a file is known by its columns
 * and a numeric `User_ID`: an export from before 2022, which has no `User_ID` and other names for the same operations, is
 * not read rather than read twice under two names. Rows have no id, and the same row can come day after day (a flat
 * interest), so a row is not one by its content: exports that overlap are joined by the engine.
 *
 * `Operation` says who the other side is. Earn, staking, the vault, Launchpool, Launchpad, distributions, commission,
 * liquidity farming and dual savings are each an account of Binance's; a deposit or a withdrawal never says from or to
 * whom, so it is left for a record that does. A trade is a row for each coin of each fill and for its fee, all in the
 * same second: one record, whose lines of one coin add up. A sweep of small balances into BNB debits each coin and credits
 * BNB, a second or so apart, and is one trade with a line for each coin. A withdrawal whose fee is included says what
 * left, but not what the fee was.
 */
internal const val BINANCE_CSV =
    """
    {
      "name": "Binance CSV",
      "institution": "Binance",
      "recognise": {
        "kind": "csv",
        "columns": ["User_ID", "UTC_Time", "Account", "Operation", "Coin", "Change", "Remark"],
        "if": [{ "value": "{User_ID}", "matches": "^\\s*\\d+\\s*$" }]
      },
      "rules": [
        {
          "then": {
            "time": { "read": "{UTC_Time}", "formats": ["yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"], "zone": "UTC" },
            "description": "{Operation}",
            "attributes": { "Binance user id": "{User_ID}", "Binance operation": "{Operation}", "Binance remark": "{Remark}" },
            "lines": {
              "own": { "is": "own", "account": { "name": "Binance" }, "asset": $BINANCE_ASSET, "amount": "{Change}" }
            }
          }
        },
        {
          "name": "A fill of a trade, or its fee",
          "if": [{ "value": "{Operation}", "matches": "^(?:Buy|Sell|Transaction (?:Buy|Spend|Sold|Revenue|Related|Fee)|Binance Convert)$" }],
          "then": { "record": "trade {UTC_Time}", "lines": { "own": { "exchanged": true } } }
        },
        {
          "name": "A sweep of small balances into BNB",
          "if": [{ "value": "{Operation}", "matches": "^Small Assets Exchange BNB(?: \\(Spot\\))?$" }],
          "then": { "record": { "key": "small balances", "within": 2 }, "lines": { "own": { "exchanged": true } } }
        },
        {
          "name": "A fee",
          "if": [{ "value": "{Operation}", "matches": "^(?:Fee|Transaction Fee)$" }],
          "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": $BINANCE_FEE } } }
        },
        {
          "name": "A withdrawal whose fee is included",
          "if": [{ "value": "{Remark}", "matches": "fee is included" }],
          "then": { "gaps": [{ "name": "Withdrawal fee", "kind": "part" }] }
        },
        {
          "name": "Binance's own products",
          "if": [{ "value": "{Operation}", "matches": "^(?:Buy|Sell|Transaction .+|Binance Convert|Small Assets Exchange BNB.*|Fee|Deposit|Withdraw|Fiat Deposit|Fiat Withdrawal)$", "not": true }],
          "then": {
            "lines": {
              "other": {
                "is": "claimed",
                "account": {
                  "name": {
                    "read": "{Operation}",
                    "cases": [
                      { "matches": "^Simple Earn (?:Flexible|Locked) (?:Subscription|Redemption)$", "gives": "Binance Earn" },
                      { "matches": "^Simple Earn (?:Flexible (?:Interest|Airdrop)|Locked Rewards)$", "gives": "Binance Earn Rewards" },
                      { "matches": "^Staking (?:Purchase|Redemption)$", "gives": "Binance Staking" },
                      { "matches": "^Staking Rewards$", "gives": "Binance Staking Rewards" },
                      { "matches": "^BNB Vault Rewards$", "gives": "Binance Vault Rewards" },
                      { "matches": "^Launchpool Subscription/Redemption$", "gives": "Binance Launchpool" },
                      { "matches": "^Launchpool (?:Interest|Earnings Withdrawal)$", "gives": "Binance Launchpool Rewards" },
                      { "matches": "^Launchpad (?:Subscribe|Token Distribution)$", "gives": "Binance Launchpad" },
                      { "matches": "^(?:Distribution|Rewards Distribution)$", "gives": "Binance Distribution" },
                      { "matches": "^Commission (?:History|Rebate)$", "gives": "Binance Commission" },
                      { "matches": "^(?:Liquid Swap Add|Liquidity Farming Remove)$", "gives": "Binance Liquid Swap" },
                      { "matches": "^Dual Savings (?:Purchase|Settlement)$", "gives": "Binance Dual Savings" }
                    ]
                  }
                }
              }
            }
          }
        },
        {
          "name": "A deposit or a withdrawal, which never says whose",
          "if": [{ "value": "{Operation}", "matches": "^(?:Deposit|Withdraw|Fiat Deposit|Fiat Withdrawal)$" }, { "value": "{Remark}", "matches": "fee is included", "not": true }],
          "then": { "lines": { "other": { "is": "claimed" } } }
        }
      ]
    }
    """

/** An asset an item names in [field]. */
private fun binanceAsset(field: String) = """{ "ids": { "Binance asset code": "{$field}" } }"""

/** A time Binance gives in milliseconds. */
private fun binanceTime(field: String) = """{ "read": "{$field}", "formats": ["milliseconds"] }"""

/** What every Binance request whose items are history asks for: the window, page size and offset. */
private const val BINANCE_CRYPTO_HISTORY =
    """
    "items": "[*]",
    "window": { "from": "startTime", "to": "endTime", "days": 90, "goBack": 2190, "format": "milliseconds" },
    "paging": { "kind": "offset", "send": "offset", "size": 1000, "sizeParameter": "limit" }
    """

private const val BINANCE_FIAT_HISTORY =
    """
    "items": "data",
    "ok": [{ "value": "{code}", "is": "000000" }],
    "window": { "from": "beginTime", "to": "endTime", "days": 90, "goBack": 2190, "format": "milliseconds" },
    "paging": { "kind": "offset", "send": "page", "pages": true, "size": 500, "sizeParameter": "rows" }
    """

private const val BINANCE_EARN_HISTORY =
    """
    "items": "rows",
    "window": { "from": "startTime", "to": "endTime", "days": 30, "goBack": 2190, "format": "milliseconds" },
    "paging": { "kind": "offset", "send": "current", "pages": true, "size": 100, "sizeParameter": "size" }
    """

/** The quote coins whose pairs are asked about, for the coins the person has had: Binance lists thousands of pairs. */
private const val BINANCE_QUOTES =
    """["USDT", "FDUSD", "USDC", "BUSD", "TUSD", "DAI", "BTC", "ETH", "BNB", "EUR", "GBP", "TRY", "BRL", "AUD", "RUB", "UAH",
       "ZAR", "PLN", "RON", "ARS", "NGN"]"""

/** A fiat order, in or out, from or to a bank Binance never names. */
private fun binanceFiatOrder(
    type: Int,
    sign: String,
) = """
        {
          "name": "${if (type == 0) "fiatDeposits" else "fiatWithdrawals"}",
          "path": "/sapi/v1/fiat/orders",
          "query": { "transactionType": "$type" },
          $BINANCE_FIAT_HISTORY,
          "rules": [
            { "if": [{ "value": "{status}", "is": "Successful", "not": true }], "then": { "skip": "Not paid" } },
            {
              "then": {
                "time": ${binanceTime("createTime")},
                "description": "Fiat ${if (type == 0) "deposit" else "withdrawal"}",
                "identifiers": { "Binance fiat order": "{orderNo}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("fiatCurrency")} },
                  "other": { "is": "claimed" }
                }
              }
            },
            {
              "name": "Binance's fee",
              "if": [{ "value": "{totalFee}", "matches": "^[0.]*$", "not": true }],
              "then": { "lines": { "own": { "amount": ${if (type == 0) "\"{amount}\"" else """{ "sum": ["-{amount}", "-{totalFee}"] }"""} }, "fee": { "is": "fee", "feeOf": "own", "amount": "{totalFee}" } } }
            },
            { "then": { "lines": { "own": { "amount": "$sign{amount}" } } } }
          ]
        }"""

/** A purchase of a coin with a card or a bank (0), or its sale (1): a trade, whose fee is in the currency. */
private fun binanceFiatPayment(type: Int) =
    """
        {
          "name": "${if (type == 0) "fiatPurchases" else "fiatSales"}",
          "path": "/sapi/v1/fiat/payments",
          "query": { "transactionType": "$type" },
          $BINANCE_FIAT_HISTORY,
          "rules": [
            { "if": [{ "value": "{status}", "is": "Completed", "not": true }], "then": { "skip": "Not paid" } },
            {
              "then": {
                "time": ${binanceTime("createTime")},
                "description": "${if (type == 0) "Buy" else "Sell"} {cryptoCurrency} with {fiatCurrency}",
                "identifiers": { "Binance fiat payment": "{orderNo}" },
                "lines": {
                  "coin": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("cryptoCurrency")},
                            "amount": "${if (type == 0) "" else "-"}{obtainAmount}", "exchanged": true },
                  "fiat": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("fiatCurrency")},
                            "amount": "${if (type == 0) "-" else ""}{sourceAmount}", "exchanged": true }
                }
              }
            },
            {
              "name": "Binance's fee",
              "if": [{ "value": "{totalFee}", "matches": "^[0.]*$", "not": true }],
              "then": { "lines": { "fee": { "is": "fee", "feeOf": "fiat", "asset": ${binanceAsset("fiatCurrency")}, "amount": "{totalFee}" } } }
            }
          ]
        }"""

/**
 * A Simple Earn reward of one kind. Binance accumulates real-time APR in the Earn wallet; bonus and historical
 * distributed rewards go to Spot. Rewards have no transaction id, so their product, type, time and amount identify them.
 * See Binance's Simple Earn Flexible Products FAQ, "How is APR calculated and distributed for Flexible Products?".
 */
private fun binanceEarnReward(type: String) =
    """
        {
          "name": "earnRewards$type",
          "path": "/sapi/v1/simple-earn/flexible/history/rewardsRecord",
          "query": { "type": "$type" },
          $BINANCE_EARN_HISTORY,
          "rules": [
            { "if": [{ "value": "{rewards}", "matches": "^[+-]?0+(?:\\.0+)?(?:[eE][+-]?\\d+)?$" }], "then": { "skip": "No reward paid" } },
            {
              "then": {
                "time": ${binanceTime("time")},
                "description": "Simple Earn reward",
                "set": { "earn product": ["{productId}", "{projectId}"] },
                "identifiers": { "Binance earn reward": "{asset} {earn product} {type} {time} {rewards}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "${if (type == "REALTIME") "Binance Earn" else "Binance"}" },
                           "asset": ${binanceAsset("asset")}, "amount": "{rewards}" },
                  "other": { "is": "claimed", "account": { "name": "Binance Earn Rewards" } }
                }
              }
            }
          ]
        }"""

/** Money between the spot wallet and the funding wallet: [type] says which way. */
private fun binanceWalletTransfer(
    type: String,
    sign: String,
) = """
        {
          "name": "${if (type == "MAIN_FUNDING") "toFunding" else "fromFunding"}",
          "path": "/sapi/v1/asset/transfer",
          "query": { "type": "$type" },
          "items": "rows",
          "window": { "from": "startTime", "to": "endTime", "days": 30, "goBack": 135, "format": "milliseconds", "skip": [{ "value": "{code}", "is": "-5026" }] },
          "paging": { "kind": "offset", "send": "current", "pages": true, "size": 100, "sizeParameter": "size" },
          "rules": [
            { "if": [{ "value": "{status}", "is": "CONFIRMED", "not": true }], "then": { "skip": "Not done" } },
            {
              "then": {
                "time": ${binanceTime("timestamp")},
                "description": "${if (type == "MAIN_FUNDING") "To" else "From"} the funding wallet",
                "identifiers": { "Binance transfer": "{tranId}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("asset")}, "amount": "$sign{amount}" },
                  "other": { "is": "claimed", "account": { "name": "Binance Funding Wallet" } }
                }
              }
            }
          ]
        }"""

/**
 * Binance's REST API, with a key that can only read, each request signed with its secret: the query, with the time it was
 * sent and how late it may arrive, signed with HMAC-SHA256 and sent as `signature`. Everything is in the one account
 * "Binance", as the export's. Deposits and withdrawals go to or come from a blockchain address, named by its network; fiat
 * orders from or to a bank Binance never names. Buying a coin with a card, converting one coin to another and sweeping
 * small balances into BNB are trades. Binance has no list of every trade: `myTrades` asks about one pair at a time, so the
 * pairs asked about are those of `exchangeInfo` whose base the person has had (in any other list) and whose quote is one of
 * the quotes people trade against, walked by trade id. `getUserAsset` is what the spot wallet holds, all of it, when it
 * answered.
 */
internal val BINANCE_API =
    """
    {
      "name": "Binance",
      "institution": "Binance",
      "api": {
        "url": "https://api.binance.com",
        "connect": {
          "page": "https://www.binance.com/en/my/settings/api-management",
          "steps": ["Open Binance's API Management page and sign in.",
                    "Create an API key (system generated) and leave only Enable Reading ticked.",
                    "Paste its API key and its secret key below."]
        },
        "auth": {
          "sign": {
            "algorithm": "hmac-sha256",
            "message": ["{@query}"],
            "put": [{ "header": "X-MBX-APIKEY", "value": "{@key}" }, { "query": "timestamp", "value": "{@millis}" },
                    { "query": "recvWindow", "value": "60000" }],
            "signature": { "query": "signature" }
          }
        }
      },
      "requests": [
        {
          "name": "deposits",
          "path": "/sapi/v1/capital/deposit/hisrec",
          $BINANCE_CRYPTO_HISTORY,
          "rules": [
            { "if": [{ "value": "{status}", "is": "1", "not": true }], "then": { "skip": "Not credited" } },
            {
              "then": {
                "time": ${binanceTime("insertTime")},
                "description": "Deposit of {coin}",
                "identifiers": { "Binance deposit": "{id}", "Blockchain transaction": "{txId}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("coin")}, "amount": "{amount}" },
                  "other": { "is": "claimed", "account": { "name": ["{network}:{address}", "{address}"] } }
                }
              }
            }
          ]
        },
        {
          "name": "withdrawals",
          "path": "/sapi/v1/capital/withdraw/history",
          $BINANCE_CRYPTO_HISTORY,
          "rules": [
            { "if": [{ "value": "{status}", "is": "6", "not": true }], "then": { "skip": "Not completed" } },
            {
              "then": {
                "time": { "read": "{applyTime}", "formats": ["yyyy-MM-dd HH:mm:ss"], "zone": "UTC" },
                "description": "Withdrawal of {coin}",
                "identifiers": { "Binance withdrawal": "{id}", "Blockchain transaction": "{txId}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("coin")},
                           "amount": { "sum": ["-{amount}", "-{transactionFee}"] } },
                  "other": { "is": "claimed", "account": { "name": ["{network}:{address}", "{address}"] }, "amount": "{amount}" }
                }
              }
            },
            {
              "name": "Binance's fee",
              "if": [{ "value": "{transactionFee}", "matches": "^[0.]*$", "not": true }],
              "then": { "lines": { "fee": { "is": "fee", "feeOf": "own", "amount": "{transactionFee}" } } }
            }
          ]
        },
        ${binanceFiatOrder(0, "")},
        ${binanceFiatOrder(1, "-")},
        ${binanceFiatPayment(0)},
        ${binanceFiatPayment(1)},
        {
          "name": "conversions",
          "path": "/sapi/v1/convert/tradeFlow",
          "items": "list",
          "window": { "from": "startTime", "to": "endTime", "days": 30, "goBack": 2190, "format": "milliseconds" },
          "rules": [
            { "if": [{ "value": "{orderStatus}", "is": "SUCCESS", "not": true }], "then": { "skip": "Not converted" } },
            {
              "then": {
                "time": ${binanceTime("createTime")},
                "description": "Convert {fromAsset} to {toAsset}",
                "identifiers": { "Binance convert order": "{orderId}" },
                "lines": {
                  "from": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("fromAsset")}, "amount": "-{fromAmount}", "exchanged": true },
                  "to": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("toAsset")}, "amount": "{toAmount}", "exchanged": true }
                }
              }
            }
          ]
        },
        {
          "name": "earnSubscriptions",
          "path": "/sapi/v1/simple-earn/flexible/history/subscriptionRecord",
          $BINANCE_EARN_HISTORY,
          "rules": [
            { "if": [{ "value": "{status}", "is": "SUCCESS", "not": true }], "then": { "skip": "Not subscribed" } },
            {
              "then": {
                "time": ${binanceTime("time")},
                "description": "Simple Earn subscription",
                "identifiers": { "Binance earn subscription": "{purchaseId}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("asset")}, "amount": "-{amount}" },
                  "other": { "is": "claimed", "account": { "name": "Binance Earn" } }
                }
              }
            }
          ]
        },
        {
          "name": "earnRedemptions",
          "path": "/sapi/v1/simple-earn/flexible/history/redemptionRecord",
          $BINANCE_EARN_HISTORY,
          "rules": [
            { "if": [{ "value": "{status}", "is": "PAID", "not": true }], "then": { "skip": "Not paid" } },
            {
              "then": {
                "time": ${binanceTime("time")},
                "description": "Simple Earn redemption",
                "identifiers": { "Binance earn redemption": "{redeemId}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("asset")}, "amount": "{amount}" },
                  "other": { "is": "claimed", "account": { "name": "Binance Earn" } }
                }
              }
            }
          ]
        },
        ${binanceEarnReward("BONUS")},
        ${binanceEarnReward("REALTIME")},
        ${binanceEarnReward("REWARDS")},
        {
          "name": "smallBalances",
          "path": "/sapi/v1/asset/dribblet",
          "items": "userAssetDribblets[*].userAssetDribbletDetails",
          "window": { "from": "startTime", "to": "endTime", "days": 30, "goBack": 2190, "format": "milliseconds" },
          "rules": [
            {
              "then": {
                "time": ${binanceTime("operateTime")},
                "description": "Small balances to BNB",
                "identifiers": { "Binance small balances": "{transId}" },
                "record": { "key": "small balances", "within": 2 },
                "lines": {
                  "from": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("fromAsset")}, "amount": "-{amount}", "exchanged": true },
                  "bnb": { "is": "own", "account": { "name": "Binance" }, "asset": { "ids": { "Binance asset code": "BNB" } },
                           "amount": { "sum": ["{transferedAmount}", "-{serviceChargeAmount}"] }, "exchanged": true },
                  "fee": { "is": "fee", "feeOf": "bnb", "asset": { "ids": { "Binance asset code": "BNB" } }, "amount": "{serviceChargeAmount}" }
                }
              }
            }
          ]
        },
        {
          "name": "distributions",
          "path": "/sapi/v1/asset/assetDividend",
          "query": { "limit": "500" },
          "items": "rows",
          "window": { "from": "startTime", "to": "endTime", "days": 180, "goBack": 2190, "format": "milliseconds" },
          "rules": [
            { "if": [{ "value": "{enInfo}", "is": "Flexible" },
                       { "value": "{@earnRewardsBONUS[asset=asset,rewards~0=amount,time~7200000=divTime].asset}", "blank": false }],
              "then": { "skip": "The same flexible reward is in the Earn history" } },
            {
              "then": {
                "time": ${binanceTime("divTime")},
                "description": ["{enInfo}", "Distribution"],
                "identifiers": { "Binance distribution": "{tranId}" },
                "lines": {
                  "own": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("asset")}, "amount": "{amount}" },
                  "other": { "is": "claimed", "account": { "name": "Binance Distribution" } }
                }
              }
            }
          ]
        },
        ${binanceWalletTransfer("MAIN_FUNDING", "-")},
        ${binanceWalletTransfer("FUNDING_MAIN", "")},
        {
          "name": "holdings",
          "path": "/sapi/v3/asset/getUserAsset",
          "method": "POST",
          "items": "[*]",
          "rules": [
            {
              "then": {
                "time": { "read": "{@responded}", "formats": ["iso"] },
                "description": "What the spot wallet holds",
                "record": "balances",
                "allBalances": true,
                "lines": {
                  "balance": { "is": "balance", "account": { "name": "Binance" }, "asset": ${binanceAsset("asset")},
                               "amount": { "sum": ["{free}", "{locked}", "{freeze}", "{withdrawing}", "{ipoable}"] } }
                }
              }
            }
          ]
        },
        {
          "name": "pairs",
          "path": "/api/v3/exchangeInfo",
          "items": "symbols",
          "keep": false,
          "signed": false
        },
        {
          "name": "trades",
          "for": "pairs",
          "if": [
            { "value": "{@pairs.baseAsset}", "is": [
              "{@holdings[*].asset}", "{@deposits[*].coin}", "{@withdrawals[*].coin}",
              "{@conversions[*].fromAsset}", "{@conversions[*].toAsset}", "{@fiatPurchases[*].cryptoCurrency}",
              "{@fiatSales[*].cryptoCurrency}", "{@earnSubscriptions[*].asset}", "{@earnRedemptions[*].asset}",
              "{@earnRewardsBONUS[*].asset}", "{@earnRewardsREALTIME[*].asset}", "{@earnRewardsREWARDS[*].asset}",
              "{@distributions[*].asset}", "{@smallBalances[*].fromAsset}", "{@toFunding[*].asset}",
              "{@fromFunding[*].asset}"] },
            { "value": "{@pairs.quoteAsset}", "is": $BINANCE_QUOTES }
          ],
          "path": "/api/v3/myTrades",
          "items": "[*]",
          "query": { "symbol": "{@pairs.symbol}", "fromId": "0" },
          "paging": { "kind": "last", "send": "fromId", "read": "id", "add": 1, "size": 1000, "sizeParameter": "limit" },
          "rules": [
            {
              "then": {
                "time": ${binanceTime("time")},
                "description": "{@pairs.baseAsset}/{@pairs.quoteAsset}",
                "identifiers": { "Binance trade": "{symbol} {id}" },
                "fillOf": { "Binance order number": "{symbol} {orderId}" },
                "lines": {
                  "base": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("@pairs.baseAsset")}, "exchanged": true },
                  "quote": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("@pairs.quoteAsset")}, "exchanged": true }
                }
              }
            },
            {
              "name": "A purchase paying its commission in what it buys",
              "if": [{ "value": "{isBuyer}", "is": "true" }, { "value": "{commissionAsset}", "is": "{@pairs.baseAsset}" }],
              "then": { "lines": { "base": { "amount": { "sum": ["{qty}", "-{commission}"] } } } }
            },
            {
              "name": "A sale paying its commission in what it sells",
              "if": [{ "value": "{isBuyer}", "is": "false" }, { "value": "{commissionAsset}", "is": "{@pairs.baseAsset}" }],
              "then": { "lines": { "base": { "amount": { "sum": ["-{qty}", "-{commission}"] } } } }
            },
            {
              "name": "A purchase paying its commission in what it pays with",
              "if": [{ "value": "{isBuyer}", "is": "true" }, { "value": "{commissionAsset}", "is": "{@pairs.quoteAsset}" }],
              "then": { "lines": { "quote": { "amount": { "sum": ["-{quoteQty}", "-{commission}"] } } } }
            },
            {
              "name": "A sale paying its commission in what it receives",
              "if": [{ "value": "{isBuyer}", "is": "false" }, { "value": "{commissionAsset}", "is": "{@pairs.quoteAsset}" }],
              "then": { "lines": { "quote": { "amount": { "sum": ["{quoteQty}", "-{commission}"] } } } }
            },
            {
              "name": "A purchase",
              "if": [{ "value": "{isBuyer}", "is": "true" }],
              "then": { "lines": { "base": { "amount": "{qty}" }, "quote": { "amount": "-{quoteQty}" } } }
            },
            {
              "name": "A sale",
              "then": { "lines": { "base": { "amount": "-{qty}" }, "quote": { "amount": "{quoteQty}" } } }
            },
            {
              "name": "Commission paid in what it buys or sells",
              "if": [{ "value": "{commissionAsset}", "is": "{@pairs.baseAsset}" }, { "value": "{commission}", "matches": "^[0.]*$", "not": true }],
              "then": { "lines": { "fee": { "is": "fee", "feeOf": "base", "asset": ${binanceAsset("commissionAsset")}, "amount": "{commission}" } } }
            },
            {
              "name": "Commission paid in the quote",
              "if": [{ "value": "{commissionAsset}", "is": "{@pairs.quoteAsset}" }, { "value": "{commission}", "matches": "^[0.]*$", "not": true }],
              "then": { "lines": { "fee": { "is": "fee", "feeOf": "quote", "asset": ${binanceAsset("commissionAsset")}, "amount": "{commission}" } } }
            },
            {
              "name": "Commission paid in a third coin, such as BNB",
              "if": [{ "value": "{commissionAsset}", "is": ["{@pairs.baseAsset}", "{@pairs.quoteAsset}"], "not": true },
                     { "value": "{commission}", "matches": "^[0.]*$", "not": true }],
              "then": {
                "lines": {
                  "paid": { "is": "own", "account": { "name": "Binance" }, "asset": ${binanceAsset("commissionAsset")}, "amount": "-{commission}", "exchanged": true },
                  "fee": { "is": "fee", "feeOf": "paid", "asset": ${binanceAsset("commissionAsset")}, "amount": "{commission}" }
                }
              }
            }
          ]
        }
      ]
    }
    """.trimIndent()
