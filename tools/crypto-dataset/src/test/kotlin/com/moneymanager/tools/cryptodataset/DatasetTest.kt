package com.moneymanager.tools.cryptodataset

import kotlin.test.Test
import kotlin.test.assertEquals

class DatasetTest {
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
