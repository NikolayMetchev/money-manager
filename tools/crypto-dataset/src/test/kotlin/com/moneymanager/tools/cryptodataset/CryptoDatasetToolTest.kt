package com.moneymanager.tools.cryptodataset

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Guards the checked-in catalog: it must be large and parse with canonical popular names. */
class CryptoDatasetToolTest {
    @Test
    fun bundledArtifactIsWellFormedAndLarge() {
        val names = bundledCryptoRows.associate { it.symbol to it.name }
        assertTrue(names.size > 10_000, "expected a large catalog, was ${names.size}")
        assertEquals("Solana", names["SOL"])
        assertEquals("Bitcoin", names["BTC"])
        assertEquals("XRP", names["XRP"])
    }
}
