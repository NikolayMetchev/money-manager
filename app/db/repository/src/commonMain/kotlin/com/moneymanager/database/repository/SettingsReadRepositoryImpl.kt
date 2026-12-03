package com.moneymanager.database.repository

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.repository.SettingsReadRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SettingsReadRepositoryImpl(
    database: MoneyManagerDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SettingsReadRepository {
    private val selectQueries = database.settingsSelectQueries

    override fun getDefaultCurrencyId(): Flow<CurrencyId?> =
        selectQueries
            .selectDefaultCurrencyId()
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.default_currency_id?.let(::CurrencyId) }

    override fun getDefaultLocation(): Flow<String?> =
        selectQueries
            .selectDefaultLocation()
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.default_location }

    override fun isSetupWizardCompleted(): Flow<Boolean> =
        selectQueries
            .selectSetupWizardCompleted()
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.setup_wizard_completed == 1L }
}
