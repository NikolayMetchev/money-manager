package com.moneymanager.test.comparison

/** The scenarios that v2 can't read yet, with the items of docs/v2/plan that bring what is missing. */
val NOT_YET: Map<String, String> =
    mapOf(
        "American Express QIF + Santander QIF" to "S10, S11",
        "Binance CSV + API session" to "S22",
        "Binance CSV + Koinly (reconciliation source)" to "S22, S27",
        "Bybit CSV + overlapping API sessions" to "S23",
        "Crypto.com card + Curve export" to "S18, S21",
        "Crypto.com card + PayPal CSV (conduit)" to "S17, S21",
        "Crypto.com card + PayPal CSV (split conduit)" to "S17, S21",
        "Crypto.com card + two overlapping Curve exports" to "S18, S21",
        "Freetrade ISA + Monzo (placeholder other side)" to "S13, S19",
        "Kraken overlapping API sessions" to "S24",
        "Monzo + Freetrade ISA with two like top-ups" to "S13, S19",
        "Monzo CSV + overlapping API sessions" to "S13",
        "Monzo personal + joint" to "S13",
        "PayPal CSV + API session" to "S17",
        "Revolut EUR + USD statements (acrossFiles)" to "S16",
        "Santander QIF + two American Express statements" to "S10, S11",
        "Two overlapping Santander QIF statements" to "S10",
    )

/** The balances that v2 gives differently on purpose. What can be in here is in docs/v2/differences/database, "What must not change". */
val INTENDED: List<IntendedDifference> = emptyList()
