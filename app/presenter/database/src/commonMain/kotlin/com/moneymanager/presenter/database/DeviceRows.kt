package com.moneymanager.presenter.database

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.database.Ledger
import com.moneymanager.database.sizeBytes
import com.moneymanager.presenter.parts.sizeText
import com.moneymanager.presenter.setup.RowSays
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.query.SetupQueries
import com.moneymanager.remotestorage.sync.CloudDatabases
import kotlinx.coroutines.withContext

/** What the Set-up list says of the database, the databases and the credentials file. */
class DeviceRows(
    private val ledger: Ledger,
    private val database: DatabasePages,
    private val databases: DatabasesPages,
    private val cloud: CloudDatabases,
    private val vault: CredentialVault,
) {
    suspend fun row(page: SetupPage): RowSays? =
        withContext(ioDispatcher) {
            when (page) {
                SetupPage.DATABASE -> database()
                SetupPage.DATABASES -> RowSays(databases.list().size.toString())
                SetupPage.CREDENTIALS -> credentials()
                else -> null
            }
        }

    private suspend fun database(): RowSays {
        val binding = cloud.binding(ledger.location)
        val found = database.card().problems
        val needs =
            when {
                binding?.behind == true -> "A newer copy is in the cloud"
                found > 0 -> "The check found a problem"
                binding != null && ledger.mark() != binding.syncedMark -> "Not saved to the cloud"
                else -> null
            }
        val size = sizeText(ledger.sizeBytes())
        return RowSays(needs ?: if (binding == null) size else "$size, in the cloud", needs != null)
    }

    private suspend fun credentials(): RowSays =
        when (vault.state.value) {
            is VaultState.Unlocked -> RowSays("Unlocked")
            is VaultState.Locked -> RowSays("Locked")
            else -> RowSays("No file yet", SetupQueries(ledger.database).connections().isNotEmpty())
        }
}
