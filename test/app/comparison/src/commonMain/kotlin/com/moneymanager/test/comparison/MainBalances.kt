package com.moneymanager.test.comparison

import com.moneymanager.bigdecimal.BigDecimal

/**
 * What `main` makes of each scenario, as it was when its code left this branch (commit 2b754c5ca). The accounts of
 * Koinly and the like are left out: v2 keeps what another program says without making accounts of it
 * (docs/v2/design/database/reconciliation.md, "Comparison sources").
 */
private val MAIN: Map<String, List<Triple<String, String, String>>> =
    mapOf(
        "Santander QIF + two American Express statements" to
            listOf(
                Triple("AMERICAN EXPRESS", "GBP", "5337.75"),
                Triple("SAINSBURY'S", "GBP", "16.1"),
                Triple("Santander", "GBP", "-5353.85"),
            ),
        "Crypto.com card + two overlapping Curve exports" to
            listOf(
                Triple("Amazon", "CURVECASH", "208"),
                Triple("Crypto.com Card", "GBP", "-32.31"),
                Triple("Curve Cash", "CURVECASH", "-183"),
                Triple("Curve Cashback", "CURVECASH", "-25"),
                Triple("Lastpass.com", "GBP", "32.31"),
            ),
        "Monzo + Freetrade ISA with two like top-ups" to
            listOf(
                Triple("Freetrade ISA", "GBP", "2000"),
                Triple("Freetrade Top Ups", "GBP", "-1000"),
                Triple("Monzo", "GBP", "-1000"),
            ),
        "Two overlapping Santander QIF statements" to
            listOf(
                Triple("AMERICAN EXPRESS", "GBP", "1352.23"),
                Triple("Santander", "GBP", "-1369.55"),
                Triple("VANGUARD", "GBP", "17.32"),
            ),
        "Monzo personal + joint" to
            listOf(
                Triple("Landlord", "GBP", "900"),
                Triple("Monzo Joint", "GBP", "100"),
                Triple("Monzo", "GBP", "-1012.4"),
                Triple("Tesco", "GBP", "12.4"),
            ),
        "Freetrade ISA + Monzo (placeholder other side)" to
            listOf(
                Triple("Freetrade ISA", "EXFD", "202"),
                Triple("Freetrade ISA", "GBP", "1.38"),
                Triple("Freetrade Interest", "GBP", "-0.02"),
                Triple("Landlord", "GBP", "1000"),
                Triple("Monzo", "GBP", "-2000"),
            ),
        "American Express QIF + Santander QIF" to
            listOf(
                Triple("AMERICAN EXPRESS", "GBP", "5337.75"),
                Triple("SAINSBURY'S", "GBP", "16.1"),
                Triple("Santander", "GBP", "-5353.85"),
            ),
        "Revolut EUR + USD statements (acrossFiles)" to
            listOf(
                Triple("ATM", "USD", "50"),
                Triple("Deichmann", "EUR", "22.35"),
                Triple("Revolut Fees", "USD", "1.5"),
                Triple("Revolut", "EUR", "-222.35"),
                Triple("Revolut", "USD", "178.5"),
            ),
        "Crypto.com card + PayPal CSV (conduit)" to
            listOf(
                Triple("Crypto.com Card", "GBP", "-42.45"),
                Triple("Frank Frumento", "GBP", "-8"),
                Triple("PayPal Bank Transfers", "GBP", "8"),
                Triple("Pret-a-Portrait Ltd", "GBP", "17.39"),
                Triple("UBER PAYMENTS UK LIMITED", "GBP", "21.92"),
                Triple("Uber Technologies, Inc", "USD", "4.04"),
            ),
        "Crypto.com card + PayPal CSV (split conduit)" to
            listOf(
                Triple("Crypto.com Card", "GBP", "-129.66"),
                Triple("UBER PAYMENTS UK LIMITED", "GBP", "107.81"),
                Triple("Uber Technologies, Inc", "USD", "28.08"),
            ),
        "PayPal CSV + API session" to
            listOf(
                Triple("Alice Buyer", "GBP", "-100"),
                Triple("Coffee Roasters", "GBP", "16"),
                Triple("PayPal Currency Conversion", "GBP", "10"),
                Triple("PayPal Currency Conversion", "USD", "-12.5"),
                Triple("PayPal GBP Fees", "GBP", "1.59"),
                Triple("PayPal GBP", "GBP", "30.41"),
                Triple("PayPal USD", "USD", "12.5"),
                Triple("PayPal", "GBP", "32"),
                Triple("PayPal", "USD", "12.5"),
            ),
        "Crypto.com card + Curve export" to
            listOf(
                Triple("AMZN Mktp UK", "GBP", "12.99"),
                Triple("Crypto.com Card", "GBP", "-12.99"),
                Triple("Curve card 7721", "EUR", "-50"),
                Triple("Mavroni", "EUR", "50"),
            ),
        "Binance CSV + Koinly (reconciliation source)" to
            listOf(
                Triple("Binance Funding", "BTC", "-0.22013392"),
                Triple("Binance", "BTC", "0.22013392"),
            ),
        "Bybit CSV + overlapping API sessions" to
            listOf(
                Triple("BTC:bc1qwithdrawaddr", "BTC", "0.00031164"),
                Triple("Bybit Fees", "BTC", "0.000085"),
                Triple("Bybit Fees", "KASTA", "0.4928"),
                Triple("Bybit Funding", "USDT", "-1346"),
                Triple("Bybit", "BTC", "-0.00039664"),
                Triple("Bybit", "KASTA", "492.3072"),
                Triple("Bybit", "USDT", "661.017856"),
            ),
        "Binance CSV + API session" to
            listOf(
                Triple("BTC:bc1qdepositaddr", "BTC", "-0.01"),
                Triple("Binance Bank", "GBP", "1133.33"),
                Triple("Binance Earn", "XMR", "5.81"),
                Triple("Binance Fees", "GBP", "1.5"),
                Triple("Binance Fees", "LINK", "1.25"),
                Triple("Binance Fees", "USDT", "12"),
                Triple("Binance", "BTC", "0.31"),
                Triple("Binance", "GBP", "-1134.83"),
                Triple("Binance", "LINK", "-82.358"),
                Triple("Binance", "USDT", "-12012"),
                Triple("Binance", "XMR", "-5.81"),
                Triple("ETH:0xwithdrawaddr", "LINK", "81.108"),
            ),
        "Kraken overlapping API sessions" to
            listOf(
                Triple("Kraken Funding", "USD", "100"),
                Triple("Kraken", "BTC", "0.41"),
                Triple("Kraken", "USD", "-16000.27"),
                Triple("bc1qsenderaddr", "BTC", "-0.01"),
            ),
        "Monzo CSV + overlapping API sessions" to
            listOf(
                Triple("Landlord", "GBP", "900"),
                Triple("Monzo", "GBP", "-915.9"),
                Triple("Pret A Manger", "GBP", "3.5"),
                Triple("Tesco", "GBP", "12.4"),
            ),
        "Monzo + Marcus transfer" to
            listOf(
                Triple("Account 40005678", "GBP", "-25"),
                Triple("Marcus", "GBP", "25"),
            ),
    )

/** The balances that `main` gives for [scenario]. */
fun mainBalances(scenario: Scenario): Balances =
    Balances(MAIN.getValue(scenario.name).map { [account, asset, amount] -> Holding(account, asset) to BigDecimal(amount) })
