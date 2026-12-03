package com.moneymanager.database.repository.write

import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.repository.SettingsReadRepository
import com.moneymanager.domain.repository.write.SettingsWriteRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SettingsWriteRepositoryImpl(
    database: MoneyManagerDatabaseWrapper,
    reader: SettingsReadRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SettingsWriteRepository,
    SettingsReadRepository by reader {
    private val writeQueries = database.settingsWriteQueries

    override suspend fun setDefaultCurrencyId(currencyId: CurrencyId): Unit =
        withContext(dispatcher) {
            writeQueries.upsertDefaultCurrency(currencyId.id)
        }

    override suspend fun setDefaultLocation(code: String?): Unit =
        withContext(dispatcher) {
            writeQueries.upsertDefaultLocation(code)
        }

    override suspend fun setSetupWizardCompleted(completed: Boolean): Unit =
        withContext(dispatcher) {
            writeQueries.upsertSetupWizardCompleted(if (completed) 1L else 0L)
        }
}
