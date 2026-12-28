package com.moneymanager.domain.repository

import com.moneymanager.domain.model.setup.AssetDetail
import com.moneymanager.domain.model.setup.AssetEntry
import com.moneymanager.domain.model.setup.AssetHeld

/** The currencies and other things that amounts are in. */
interface AssetReadRepository {
    suspend fun assets(): List<AssetEntry>

    /** Those not merged into another, with what our accounts hold of each together. */
    suspend fun assetsHeld(): List<AssetHeld>

    /** Null if there is no such asset. One merged into another is that one. */
    suspend fun asset(id: Long): AssetDetail?
}
