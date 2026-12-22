package com.moneymanager.core.sampledata

/** How much everyday history a sample holds, on top of the example of each feature. */
data class SampleSize(
    val everydayPayments: Int,
) {
    init {
        require(everydayPayments >= 0)
    }

    companion object {
        val SMALL = SampleSize(200)
        val MEDIUM = SampleSize(2_000)
        val LARGE = SampleSize(20_000)
    }
}
