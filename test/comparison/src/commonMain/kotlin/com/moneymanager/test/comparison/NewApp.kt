package com.moneymanager.test.comparison

/** v2, as far as the comparison sees it. */
fun interface NewApp {
    /** What it makes of [gift], or null while it can't read every source in it. */
    suspend fun balances(gift: Gift): Balances?
}

/** v2 as it is now: it has no engine and no strategies, so it can't read anything (docs/v2/plan, F3 and S10 to S28). */
val newApp = NewApp { null }
