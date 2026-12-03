package com.moneymanager.database.repository

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.moneymanager.database.mapper.CryptoMapper
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.AliasPublisher
import com.moneymanager.domain.model.AssetAlias
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.repository.CryptoReadRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class CryptoReadRepositoryImpl(
    database: MoneyManagerDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : CryptoReadRepository {
    private val selectQueries = database.cryptoSelectQueries
    private val aliasQueries = database.assetAliasSelectQueries

    override fun getAllCryptoAssets(): Flow<List<CryptoAsset>> =
        selectQueries
            .selectAll()
            .asFlow()
            .mapToList(dispatcher)
            .map(CryptoMapper::mapList)

    override fun getCryptoAssetById(id: CryptoId): Flow<CryptoAsset?> =
        selectQueries
            .selectById(id.id)
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.let(CryptoMapper::map) }

    override fun getCryptoAssetByCode(code: String): Flow<CryptoAsset?> =
        selectQueries
            .selectByCode(code)
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.let(CryptoMapper::map) }

    override fun getAssetAliases(): Flow<List<AssetAlias>> =
        aliasQueries
            .selectAll { alias, assetCode, publisher -> AssetAlias(alias, assetCode, AliasPublisher.fromId(publisher)) }
            .asFlow()
            .mapToList(dispatcher)

    override fun getSystemCreatedCryptoAssets(): Flow<List<CryptoAsset>> =
        selectQueries
            .selectSystemCreated()
            .asFlow()
            .mapToList(dispatcher)
            .map(CryptoMapper::mapList)
}
