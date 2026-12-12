@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.moneymanager.domain.model.Asset
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling

/**
 * A searchable picker over every [Asset] — fiat currencies and crypto assets combined — used where a
 * leg can be denominated in either (e.g. a trade). Mirrors [CurrencyPicker] but returns the full
 * [Asset] so callers can build a [com.moneymanager.domain.model.Money] directly.
 */
@Composable
fun AssetPicker(
    selectedAssetId: AssetId?,
    onAssetSelected: (Asset) -> Unit,
    label: String,
    currencyRepository: CurrencyReadRepository,
    cryptoRepository: CryptoReadRepository,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String = "Type to search...",
    isError: Boolean = false,
    focusRequester: FocusRequester? = null,
    onSubmit: (() -> Unit)? = null,
) {
    val currencies by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        currencyRepository.getAllCurrencies()
    }
    val cryptos by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        cryptoRepository.getAllCryptoAssets()
    }

    val assets: List<Asset> = remember(currencies, cryptos) { currencies + cryptos }

    var showCreateCryptoDialog by remember { mutableStateOf(false) }
    // A just-created crypto asset isn't in `assets` until its flow re-emits; select it once it arrives.
    var pendingCryptoId by remember { mutableStateOf<CryptoId?>(null) }
    LaunchedEffect(assets, pendingCryptoId) {
        val pid = pendingCryptoId ?: return@LaunchedEffect
        assets.firstOrNull { it.id == pid }?.let {
            onAssetSelected(it)
            pendingCryptoId = null
        }
    }

    fun label(asset: Asset): String {
        val kind = if (asset is CryptoAsset) " (crypto)" else ""
        return "${asset.code} - ${asset.name}$kind"
    }

    SearchableDropdown(
        selectedText = assets.find { it.id == selectedAssetId }?.let { label(it) }.orEmpty(),
        label = label,
        rows = { query ->
            DropdownRows(
                pinned = listOf(DropdownRow("+ Create New Crypto Asset") { showCreateCryptoDialog = true }),
                options =
                    assets
                        .filter { matchesQuery(query, it.code, it.name) }
                        .map { asset -> DropdownRow(label(asset)) { onAssetSelected(asset) } },
            )
        },
        modifier = modifier,
        enabled = enabled,
        isError = isError,
        placeholder = placeholder,
        focusRequester = focusRequester,
        onSubmit = onSubmit,
    )

    if (showCreateCryptoDialog) {
        CreateCryptoDialog(
            onCryptoCreated = { cryptoId ->
                pendingCryptoId = cryptoId
                showCreateCryptoDialog = false
            },
            onDismiss = { showCreateCryptoDialog = false },
        )
    }
}
