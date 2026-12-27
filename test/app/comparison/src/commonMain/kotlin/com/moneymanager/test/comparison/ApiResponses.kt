package com.moneymanager.test.comparison

internal const val BYBIT_UID = "12345678"

// Bybit's real responses, down to successAt = "0" and the fetch window in the marker URL.
internal val BYBIT_DEPOSIT =
    "https://api.bybit.com/v5/asset/deposit/query-record?ep=v5/asset/deposit/query-record&ws=1640736000000&we=1643327999999&pg=0" to
        """
        {"retCode":0,"retMsg":"success","result":{"rows":[{"coin":"USDT","chain":"ETH","amount":"1346",
        "txID":"0xdeposit","status":3,"toAddress":"0xbybit","tag":"","depositFee":"","successAt":"0",
        "confirmations":"30","txIndex":"200","blockHash":"","batchReleaseLimit":"-1","depositType":"0",
        "fromAddress":"","id":"3562579"}],"nextPageCursor":""},"retExtInfo":{},"time":1790930541991}
        """.trimIndent()

internal val BYBIT_WITHDRAWAL =
    "https://api.bybit.com/v5/asset/withdraw/query-record?ep=v5/asset/withdraw/query-record&ws=1697760000000&we=1700351999999&pg=0" to
        """
        {"retCode":0,"retMsg":"success","result":{"rows":[{"coin":"BTC","chain":"BTC","amount":"0.00031164",
        "txID":"withdrawtx","status":"success","toAddress":"bc1qwithdrawaddr","tag":"","withdrawFee":"0.000085",
        "createTime":"1699867096000","updateTime":"1699868403000","withdrawId":"26711021","withdrawType":0}],
        "nextPageCursor":""},"retExtInfo":{},"time":1790930647825}
        """.trimIndent()

// Binance's API stamps every movement to the millisecond where the export truncates to the second, and reports the
// withdrawals net of the charge it books beside them.
internal val BINANCE_RESPONSES =
    listOf(
        // The pairs, which say what each side of a trade's symbol is.
        "https://api.binance.com/api/v3/exchangeInfo" to
            """{"symbols":[{"symbol":"BTCUSDT","baseAsset":"BTC","quoteAsset":"USDT"}]}""",
        "https://api.binance.com/sapi/v1/capital/deposit/hisrec?ep=sapi/v1/capital/deposit/hisrec" to
            """
            [{"id":"d1","coin":"BTC","amount":"0.01000000","status":1,"address":"bc1qdepositaddr",
              "network":"BTC","txId":"onchain-dep-1","insertTime":1700000001450}]
            """.trimIndent(),
        "https://api.binance.com/api/v3/myTrades?ep=api/v3/myTrades&fv=BTCUSDT" to
            """
            [{"symbol":"BTCUSDT","id":28457,"orderId":1000,"price":"40000.00","qty":"0.10000000",
              "quoteQty":"4000.00","commission":"4.00000000","commissionAsset":"USDT","time":1700000005775,
              "isBuyer":true},
             {"symbol":"BTCUSDT","id":28458,"orderId":1000,"price":"40000.00","qty":"0.20000000",
              "quoteQty":"8000.00","commission":"8.00000000","commissionAsset":"USDT","time":1700000005775,
              "isBuyer":true}]
            """.trimIndent(),
        "https://api.binance.com/sapi/v1/fiat/orders?ep=sapi/v1/fiat/orders?transactionType=1" to
            """
            {"code":"000000","message":"success","data":[
              {"orderNo":"fw1","fiatCurrency":"GBP","amount":"1133.33","totalFee":"1.5","status":"Successful",
               "createTime":1700000012000}
            ],"total":1,"success":true}
            """.trimIndent(),
        "https://api.binance.com/sapi/v1/capital/withdraw/history?ep=sapi/v1/capital/withdraw/history" to
            """
            [{"id":"w1","coin":"LINK","amount":"81.10800000","transactionFee":"1.25000000","status":6,
              "address":"0xwithdrawaddr","network":"ETH","txId":"onchain-wd-1","applyTime":"2023-11-14 22:19:30"}]
            """.trimIndent(),
        "https://api.binance.com/sapi/v1/simple-earn/flexible/history/subscriptionRecord" +
            "?ep=sapi/v1/simple-earn/flexible/history/subscriptionRecord" to
            """
            {"rows":[{"purchaseId":26055,"asset":"XMR","amount":"5.81000000","time":1700000006320,"status":"SUCCESS"}],"total":1}
            """.trimIndent(),
    )

// Kraken keys its trades and ledger entries by id, and names assets by their legacy codes (XXBT, ZUSD).
internal val KRAKEN_TRADES =
    "https://api.kraken.com/0/private/TradesHistory?ep=0/private/TradesHistory" to
        """
        {"error":[],"result":{"trades":{
          "TCWJEG-FL4SZ-3FKGH6":{"ordertxid":"O1","pair":"XXBTZUSD","time":1700000000.100,"type":"buy",
           "price":"40000.54","cost":"20000.27","vol":"0.5","fee":"0.05","trade_id":"t1"},
          "TCWJEG-FL4SZ-3FKGH7":{"ordertxid":"O2","pair":"XXBTZUSD","time":1700000000.200,"type":"sell",
           "price":"41000.00","cost":"4100.00","vol":"0.1","fee":"0.52","trade_id":"t2"}
        },"count":2}}
        """.trimIndent()

internal val KRAKEN_DEPOSITS =
    "https://api.kraken.com/0/private/Ledgers?type=deposit?ep=0/private/Ledgers?type=deposit" to
        """
        {"error":[],"result":{"ledger":{
          "LG1":{"refid":"REF1","time":1700000001.5,"asset":"XXBT","amount":"0.01","fee":"0.0000"}
        },"count":1}}
        """.trimIndent()

internal val KRAKEN_WITHDRAWALS =
    "https://api.kraken.com/0/private/Ledgers?type=withdrawal?ep=0/private/Ledgers?type=withdrawal" to
        """
        {"error":[],"result":{"ledger":{
          "LG2":{"refid":"REF2","time":1700000002.5,"asset":"ZUSD","amount":"-100.00","fee":"0.0000"}
        },"count":1}}
        """.trimIndent()

internal val KRAKEN_DEPOSIT_STATUS =
    "https://api.kraken.com/0/private/DepositStatus?ep=0/private/DepositStatus" to
        """
        {"error":[],"result":[
          {"method":"Bitcoin","asset":"XBT","refid":"REF1","txid":"onchain-abc","info":"bc1qsenderaddr","amount":"0.01","time":1700000001}
        ]}
        """.trimIndent()

private const val MONZO_ACCOUNT_ID = "acc_00009ORACLE00000000001"

internal val MONZO_ACCOUNTS =
    "https://api.monzo.com/accounts" to
        """
        {"accounts": [{"id": "$MONZO_ACCOUNT_ID", "closed": false, "created": "2022-01-01T00:00:00.000Z",
          "description": "user_00009ORACLE0000user", "type": "uk_retail", "currency": "GBP"}]}
        """.trimIndent()

// Monzo's amounts are in pence; its ids are the export's Transaction IDs.
internal const val MONZO_TX_1 =
    """
    {"id": "tx_api_1", "account_id": "$MONZO_ACCOUNT_ID", "created": "2023-11-20T08:01:00.000Z", "amount": -1240,
     "currency": "GBP", "description": "TESCO STORES", "merchant": {"name": "Tesco"}, "counterparty": {}}
    """.trimIndent()

internal const val MONZO_TX_2 =
    """
    {"id": "tx_api_2", "account_id": "$MONZO_ACCOUNT_ID", "created": "2023-11-21T18:30:00.000Z", "amount": -90000,
     "currency": "GBP", "description": "RENT", "merchant": null, "counterparty": {"name": "Landlord"}}
    """.trimIndent()

internal const val MONZO_TX_3 =
    """
    {"id": "tx_api_3", "account_id": "$MONZO_ACCOUNT_ID", "created": "2023-11-22T12:00:00.000Z", "amount": -350,
     "currency": "GBP", "description": "PRET A MANGER", "merchant": {"name": "Pret A Manger"}, "counterparty": {}}
    """.trimIndent()

internal fun monzoTransactions(vararg transactions: String): Pair<String, String> =
    "https://api.monzo.com/transactions?account_id=$MONZO_ACCOUNT_ID&limit=100" to
        """{"transactions": [${transactions.joinToString(",\n")}]}"""

private const val PAYPAL_API = "https://api-m.paypal.com/v1/reporting"

private val PAYPAL_BALANCES =
    "$PAYPAL_API/balances" to
        """
        {"balances": [
          {"currency": "GBP", "primary": true, "total_balance": {"currency_code": "GBP", "value": "40.41"}},
          {"currency": "USD", "total_balance": {"currency_code": "USD", "value": "12.50"}}
        ], "account_id": "MERCHANT123", "as_of_time": "2025-11-30T00:00:00Z"}
        """.trimIndent()

/** One Transaction Search item as PayPal formats it: an offset without a colon, signed decimal amounts. */
private fun payPalItem(
    id: String,
    eventCode: String,
    timestamp: String,
    currency: String,
    amount: String,
    fee: String? = null,
    status: String = "S",
    payerName: String? = null,
): String {
    val feeJson = fee?.let { """, "fee_amount": {"currency_code": "$currency", "value": "$it"}""" }.orEmpty()
    val payerJson =
        payerName
            ?.let { """, "payer_info": {"email_address": "payer@example.com", "payer_name": {"alternate_full_name": "$it"}}""" }
            .orEmpty()
    return """
        {"transaction_info": {"transaction_id": "$id", "transaction_event_code": "$eventCode",
          "transaction_initiation_date": "$timestamp", "transaction_amount": {"currency_code": "$currency", "value": "$amount"},
          "transaction_status": "$status"$feeJson}$payerJson}
        """.trimIndent()
}

private fun payPalTransactions(
    currency: String,
    vararg items: String,
): Pair<String, String> =
    "$PAYPAL_API/transactions?transaction_currency=$currency&fields=all&balance_affecting_records_only=Y" +
        "&start_date=2025-11-01T00:00:00Z&end_date=2025-12-01T00:00:00Z&page=1&page_size=500" to
        """{"transaction_details": [${items.joinToString(",\n")}], "page": 1, "total_items": ${items.size}, "total_pages": 1}"""

internal val PAYPAL_RESPONSES =
    listOf(
        PAYPAL_BALANCES,
        payPalTransactions(
            "GBP",
            payPalItem("PAY1", "T0006", "2025-11-03T09:00:00+0000", "GBP", "50.00", fee = "-1.59", payerName = "Alice Buyer"),
            payPalItem("PAY2", "T0006", "2025-11-04T09:00:00+0000", "GBP", "-8.00", payerName = "Coffee Roasters"),
            payPalItem("CNV1", "T0200", "2025-11-05T09:00:00+0000", "GBP", "-10.00"),
            payPalItem("DEN1", "T0006", "2025-11-06T09:00:00+0000", "GBP", "-99.00", status = "D", payerName = "Coffee Roasters"),
        ),
        payPalTransactions("USD", payPalItem("CNV2", "T0200", "2025-11-05T09:00:00+0000", "USD", "12.50")),
    )
