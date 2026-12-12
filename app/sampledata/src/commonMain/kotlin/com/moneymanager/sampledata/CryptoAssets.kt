package com.moneymanager.sampledata

import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.Source
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportCryptoIntent
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.LocalCryptoKey

private val CRYPTO_ASSETS =
    listOf(
        "BTC" to "Bitcoin",
        "ETH" to "Ethereum",
        "SOL" to "Solana",
        "USDC" to "USD Coin",
        "USDT" to "Tether",
        "DOGE" to "Dogecoin",
        "ADA" to "Cardano",
        "CRO" to "Cronos",
        "SHIB" to "Shiba Inu",
    )

internal suspend fun createCryptoAssets(
    importEngine: ImportEngine,
    source: Source,
): List<CryptoAsset> {
    val intents =
        CRYPTO_ASSETS.map { [code, name] ->
            ImportCryptoIntent(key = LocalCryptoKey("crypto-$code"), source = source, code = code, name = name)
        }
    val result = importEngine.import(ImportBatch(cryptoAssets = intents))
    return intents.mapIndexed { index, intent ->
        val [code, name] = CRYPTO_ASSETS[index]
        CryptoAsset(id = result.createdCryptoIds.getValue(intent.key), code = code, name = name)
    }
}
