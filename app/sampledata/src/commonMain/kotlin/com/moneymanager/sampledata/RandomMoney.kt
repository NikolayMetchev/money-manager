package com.moneymanager.sampledata

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.Asset
import com.moneymanager.domain.model.Money
import kotlin.random.Random

/**
 * A random amount between [minMajor] and [maxMajor] major units, built directly in the asset's own
 * minor units so it is exact for every scale factor — 1 (JPY), 100 (USD), 1000 (BHD) and 10^18
 * (crypto). Constructing a fixed 2-decimal [com.moneymanager.bigdecimal.BigDecimal] and converting it
 * would throw "Rounding necessary" on a zero-decimal currency.
 */
internal fun randomMoney(
    random: Random,
    asset: Asset,
    minMajor: Long,
    maxMajor: Long,
): Money {
    val major = random.nextLong(minMajor, maxMajor + 1)
    // Zero-decimal assets have no minor part; everything else gets a random fraction, which for crypto
    // means a full 18 significant decimals.
    val fraction = if (asset.scaleFactor > 1) random.nextLong(1, asset.scaleFactor) else 0L
    val minorUnits = BigInteger(major) * BigInteger(asset.scaleFactor) + BigInteger(fraction)
    return Money(minorUnits, asset)
}
