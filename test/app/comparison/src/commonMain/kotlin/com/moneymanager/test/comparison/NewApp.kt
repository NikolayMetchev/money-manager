package com.moneymanager.test.comparison

/** v2, as far as the comparison sees it. */
fun interface NewApp {
    /** What it makes of [gift], or null while it can't read every source in it. */
    suspend fun balances(gift: Gift): Balances?
}
