package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.CryptoCatalogRefresher
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.ui.components.SettingsSectionCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Refreshes the bundled crypto-asset name catalog from the network. */
@Composable
internal fun CryptoCatalogCard(cryptoCatalogRefresher: CryptoCatalogRefresher) {
    val scope = rememberSchemaAwareCoroutineScope()
    var isRefreshingCrypto by remember { mutableStateOf(false) }
    var cryptoMessage by remember { mutableStateOf<String?>(null) }
    var cryptoError by remember { mutableStateOf<String?>(null) }
    SettingsSectionCard(title = "Crypto") {
        Text(
            text =
                "Import creates crypto assets on demand and names them from a bundled catalog. " +
                    "Update it to pick up newly listed coins.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(
            onClick = {
                isRefreshingCrypto = true
                cryptoMessage = null
                cryptoError = null
                scope.launch {
                    try {
                        val count = cryptoCatalogRefresher.refresh()
                        cryptoMessage = "Updated crypto list ($count entries)."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (expected: Exception) {
                        cryptoError = "Failed to update crypto list: ${expected.message}"
                    } finally {
                        isRefreshingCrypto = false
                    }
                }
            },
            enabled = !isRefreshingCrypto,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isRefreshingCrypto) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Text("Update crypto list")
            }
        }
        cryptoError?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        cryptoMessage?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
