package com.moneymanager.tools.cryptodataset

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DatasetTest {
    @Test
    fun theBundledListIsLargeAndNamesPopularCoins() {
        val names = parseCryptoDatasetEntries(GeneratedCryptoDataset.COINS_TSV).associate { it.symbol to it.name }

        assertTrue(names.size > 10_000, "expected a large list, was ${names.size}")
        assertEquals("Solana", names["SOL"])
        assertEquals("Bitcoin", names["BTC"])
        assertEquals("XRP", names["XRP"])
    }

    @Test
    fun uppercasesSymbolsAndSkipsBlankOrInvalidRows() {
        val rows = parseCryptoDatasetEntries(listOf("sol\tSolana", "\t", "\tNoSymbol", "XRP\t", "", "").joinToString("\n"))
        // A row with a blank symbol or a blank name is skipped.
        assertEquals(listOf(CryptoDatasetEntry("SOL", "Solana")), rows)
    }

    @Test
    fun renderRoundTripsAndDeduplicatesBySymbol() {
        val tsv =
            renderCryptoDataset(
                listOf(
                    CryptoDatasetEntry("sol", "Solana"),
                    CryptoDatasetEntry("BTC", "Bitcoin"),
                    CryptoDatasetEntry("SOL", "Duplicate wins-first"),
                ),
            )
        assertEquals(
            listOf(CryptoDatasetEntry("BTC", "Bitcoin"), CryptoDatasetEntry("SOL", "Solana")),
            parseCryptoDatasetEntries(tsv),
        )
    }

    @Test
    fun aliasColumnRoundTrips() {
        val entries = listOf(CryptoDatasetEntry("LUNA", "Terra"), CryptoDatasetEntry("LUNC", "Classic", aliasOf = "LUNA"))
        assertEquals(entries, parseCryptoDatasetEntries(renderCryptoDataset(entries)))
    }
}
