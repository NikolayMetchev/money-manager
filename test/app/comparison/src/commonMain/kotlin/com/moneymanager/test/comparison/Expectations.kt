package com.moneymanager.test.comparison

/** The scenarios that v2 can't read yet, with the items of docs/v2/plan that bring what is missing. */
val NOT_YET: Map<String, String> =
    emptyMap()

private const val PAYPAL = "PayPal CSV + API session"
private const val TWICE = "main counted each item twice, from the activity download and from the API"
private const val PER_CURRENCY = "main's API booked to an account for each currency, which in v2 is the one PayPal account"
private const val FEE_ACCOUNT = "PayPal's fee goes to the fee account of the one PayPal account, not one for each currency"
private const val CONVERSION = "a conversion is one trade on the PayPal account, with no conversion intermediary"
private const val TOP_UPS = "a top-up the bank's record doesn't meet waits on Unidentified, not on a placeholder account of its own"
private const val CURVE_TWICE = "Crypto.com card + two overlapping Curve exports"
private const val CURVE_CASH = "Curve Cash is in points, the asset Curve calls CPT, not one named CURVECASH"
private const val PLACEHOLDER = "money nobody else's record meets waits on Unidentified, not on a placeholder account of its own"

/** The balances that v2 gives differently on purpose. What can be in here is in docs/v2/differences/database, "What must not change". */
val INTENDED: List<IntendedDifference> =
    listOf(
        differs("Binance CSV + Koinly (reconciliation source)", "Binance Funding", "BTC", "-0.22013392", "0", PLACEHOLDER),
        differs("Binance CSV + Koinly (reconciliation source)", "Unidentified", "BTC", "0", "-0.22013392", PLACEHOLDER),
        differs("Kraken overlapping API sessions", "Kraken Funding", "USD", "100", "0", PLACEHOLDER),
        differs("Kraken overlapping API sessions", "Unidentified", "USD", "0", "100", PLACEHOLDER),
        differs("Bybit CSV + overlapping API sessions", "Bybit Funding", "USDT", "-1346", "0", PLACEHOLDER),
        differs("Bybit CSV + overlapping API sessions", "Unidentified", "USDT", "0", "-1346", PLACEHOLDER),
        differs("Binance CSV + API session", "Binance Bank", "GBP", "1133.33", "0", PLACEHOLDER),
        differs("Binance CSV + API session", "Unidentified", "GBP", "0", "1133.33", PLACEHOLDER),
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
        differs(CURVE_TWICE, "Amazon", "CURVECASH", "208", "0", CURVE_CASH),
        differs(CURVE_TWICE, "Amazon", "CPT", "0", "208", CURVE_CASH),
        differs(CURVE_TWICE, "Curve Cash", "CURVECASH", "-183", "0", CURVE_CASH),
        differs(CURVE_TWICE, "Curve Cash", "CPT", "0", "-183", CURVE_CASH),
        differs(CURVE_TWICE, "Curve Cashback", "CURVECASH", "-25", "0", CURVE_CASH),
        differs(CURVE_TWICE, "Curve Cashback", "CPT", "0", "-25", CURVE_CASH),
        differs("Crypto.com card + PayPal CSV (conduit)", "PayPal Bank Transfers", "GBP", "8", "0", PLACEHOLDER),
        differs("Crypto.com card + PayPal CSV (conduit)", "Unidentified", "GBP", "0", "8", PLACEHOLDER),
        differs("Crypto.com card + Curve export", "Curve card 7721", "EUR", "-50", "0", "The saved card number identifies the account"),
        differs("Crypto.com card + Curve export", "Crypto.com Card", "EUR", "0", "-50", "The saved card number identifies the account"),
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
