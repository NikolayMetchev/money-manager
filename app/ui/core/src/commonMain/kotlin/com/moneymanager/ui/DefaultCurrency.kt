package com.moneymanager.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import kotlinx.coroutines.flow.onEach

/** The database's default currency, and whether it has been read yet: a null [id] before that means nothing. */
internal class DefaultCurrency(
    val id: CurrencyId?,
    val loaded: Boolean,
)

/** Collected above the setup wizard, so the value is already there when the wizard closes. */
@Composable
internal fun rememberDefaultCurrency(host: AppHost): DefaultCurrency {
    var loaded by remember { mutableStateOf(false) }
    val id by host.services.settings.settingsRepository
        .getDefaultCurrencyId()
        .onEach { loaded = true }
        .collectAsStateWithSchemaErrorHandling(initial = null)
    return DefaultCurrency(id, loaded)
}
