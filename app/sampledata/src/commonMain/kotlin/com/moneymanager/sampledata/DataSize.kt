package com.moneymanager.sampledata

import kotlin.random.Random

/**
 * How much data [generateSampleData] produces. SMALL still covers every feature (crypto, trades,
 * orders, fees, pass-throughs, conversions); LARGE additionally stresses the app with a database the
 * size of a heavy real-world user's.
 */
enum class DataSize(
    val label: String,
    val accountCount: Int,
    private val heavyRange: IntRange,
    private val mediumRange: IntRange,
    private val lightRange: IntRange,
    val cryptoTransferCount: Int,
    val passThroughCount: Int,
    val conversionPairCount: Int,
    val tradeCount: Int,
    val standaloneOrderCount: Int,
) {
    // Trades and orders are written one row per transaction by the engine, so they cost roughly a
    // second each — far more than a transfer. Their counts stay small even in LARGE.
    SMALL("Small", 15, 1000..2000, 300..800, 50..150, 200, 60, 40, 60, 6),
    LARGE("Large", 100, 5000..10000, 1000..3000, 100..500, 2000, 400, 200, 400, 20),
    ;

    /** Transaction count for one account: 20% of accounts are heavy, 50% medium, the rest light. */
    fun transactionCount(
        accountIndex: Int,
        random: Random,
    ): Int {
        val range =
            when {
                accountIndex < accountCount / 5 -> heavyRange
                accountIndex < accountCount * 7 / 10 -> mediumRange
                else -> lightRange
            }
        return random.nextInt(range.first, range.last + 1)
    }
}
