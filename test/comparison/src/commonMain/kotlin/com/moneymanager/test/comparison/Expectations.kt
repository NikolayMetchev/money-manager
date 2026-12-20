package com.moneymanager.test.comparison

/** The scenarios that v2 can't read yet, with the items of docs/v2/plan that bring what is missing. */
val NOT_YET: Map<String, String> =
    mapOf(
        "Binance CSV + API session" to "S22",
        "Binance CSV + Koinly (reconciliation source)" to "S22, S27",
        "Bybit CSV + overlapping API sessions" to "S23",
        "Crypto.com card + Curve export" to "S21",
        "Crypto.com card + PayPal CSV (conduit)" to "S21",
        "Crypto.com card + PayPal CSV (split conduit)" to "S21",
        "Crypto.com card + two overlapping Curve exports" to "S21",
        "Kraken overlapping API sessions" to "S24",
    )

private const val PAYPAL = "PayPal CSV + API session"
private const val TWICE = "main counted each item twice, from the activity download and from the API"
private const val PER_CURRENCY = "main's API booked to an account for each currency, which in v2 is the one PayPal account"
private const val FEE_ACCOUNT = "PayPal's fee goes to the fee account of the one PayPal account, not one for each currency"
private const val CONVERSION = "a conversion is one trade on the PayPal account, with no conversion intermediary"
private const val TOP_UPS = "a top-up the bank's record doesn't meet waits on Unidentified, not on a placeholder account of its own"

/** The balances that v2 gives differently on purpose. What can be in here is in docs/v2/differences/database, "What must not change". */
val INTENDED: List<IntendedDifference> =
    listOf(
        differs(PAYPAL, "Alice Buyer", "GBP", "-100", "-50", TWICE),
        differs(PAYPAL, "Coffee Roasters", "GBP", "16", "8", TWICE),
        differs(PAYPAL, "PayPal", "GBP", "32", "30.41", TWICE),
        differs(PAYPAL, "PayPal GBP", "GBP", "30.41", "0", PER_CURRENCY),
        differs(PAYPAL, "PayPal USD", "USD", "12.5", "0", PER_CURRENCY),
        differs(PAYPAL, "PayPal GBP Fees", "GBP", "1.59", "0", FEE_ACCOUNT),
        differs(PAYPAL, "PayPal Fees", "GBP", "0", "1.59", FEE_ACCOUNT),
        differs(PAYPAL, "PayPal Currency Conversion", "GBP", "10", "0", CONVERSION),
        differs(PAYPAL, "PayPal Currency Conversion", "USD", "-12.5", "0", CONVERSION),
        differs("Monzo + Freetrade ISA with two like top-ups", "Freetrade Top Ups", "GBP", "-1000", "0", TOP_UPS),
        differs("Monzo + Freetrade ISA with two like top-ups", "Unidentified", "GBP", "0", "-1000", TOP_UPS),
    )

@Suppress("LongParameterList")
private fun differs(
    scenario: String,
    account: String,
    asset: String,
    old: String,
    new: String,
    reason: String,
) = IntendedDifference(scenario, Difference(Holding(account, asset), old, new), reason)
