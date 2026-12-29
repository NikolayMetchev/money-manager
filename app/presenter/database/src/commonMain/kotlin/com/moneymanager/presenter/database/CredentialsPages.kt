package com.moneymanager.presenter.database

import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.counted
import com.moneymanager.remotestorage.RemoteStorageException
import com.moneymanager.remotestorage.sync.BackupState
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CredentialBackup
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** How the credentials file stands, and what is in it by name. Nothing secret is on it. */
data class CredentialsCard(
    /** Such as "Locked" or "No file yet". */
    val stands: String,
    val file: String?,
    val unlocked: Boolean,
    val exists: Boolean,
    /** What is in it, or null while it is locked. */
    val holds: String?,
    val connections: List<String>,
)

/** The page of the credentials file (docs/v2/design/ui/setup-database.md, "Credentials"). */
class CredentialsPages(
    val vault: CredentialVault,
    private val backup: CredentialBackup? = null,
    /** Where a backup goes when it is turned on. Null where there is nothing to sign in with. */
    private val account: CloudAccount? = null,
) {
    val state: StateFlow<VaultState> get() = vault.state

    /** Null where this front end keeps no backup. */
    val backupState: StateFlow<BackupState>? get() = backup?.state

    val canTurnOnBackup: Boolean get() = account != null

    suspend fun turnOnBackup(): SaveOutcome<Preview> = attempt { checkNotNull(backup).turnOn(requireNotNull(account)) }

    suspend fun turnOffBackup(): SaveOutcome<Preview> = attempt { checkNotNull(backup).turnOff() }

    /** [theirPassword] is the backup's, where it has another one. */
    suspend fun backUpNow(theirPassword: String? = null): SaveOutcome<Preview> = attempt { checkNotNull(backup).sync(theirPassword) }

    suspend fun signInToBackup(): SaveOutcome<Preview> = attempt { checkNotNull(backup).signInAgain() }

    fun card(state: VaultState): CredentialsCard =
        when (state) {
            VaultState.Unbound -> {
                CredentialsCard("No file yet", null, unlocked = false, exists = false, holds = null, emptyList())
            }

            is VaultState.NoFile -> {
                CredentialsCard("No file yet", state.path, unlocked = false, exists = false, holds = null, emptyList())
            }

            is VaultState.Locked -> {
                CredentialsCard("Locked", state.path, unlocked = false, exists = true, holds = null, emptyList())
            }

            is VaultState.Unlocked -> {
                val connections =
                    state.bundle.apiCredentials
                        .map { it.connectionName ?: it.strategyName }
                        .sortedBy { it.lowercase() }
                val holds =
                    "${counted(connections.size.toLong(), "connection")}, " +
                        counted(
                            state.bundle.googleAccounts.size
                                .toLong(),
                            "Google account",
                        )
                CredentialsCard("Unlocked", state.path, unlocked = true, exists = true, holds, connections)
            }
        }

    /** Asks for the password, or makes a file. A person who thinks better of it is told nothing. */
    suspend fun unlock(): SaveOutcome<Preview> =
        attempt {
            try {
                val _ = vault.requireUnlocked("Unlock the credentials file")
            } catch (_: CredentialVaultLockedException) {
                // Cancelled: it stays as it was.
            }
        }

    suspend fun lock(): SaveOutcome<Preview> = attempt { vault.lock() }

    suspend fun move(to: String): SaveOutcome<Preview> = attempt { vault.moveTo(to) }

    /** Takes the file at [path] for this database, once [password] opens it. */
    suspend fun useAnother(
        path: String,
        password: String,
    ): SaveOutcome<Preview> = attempt { vault.unlock(password, path) }

    suspend fun changePassword(password: String): SaveOutcome<Preview> = attempt { vault.changePassword(password) }

    private suspend fun attempt(work: suspend () -> Unit): SaveOutcome<Preview> =
        withContext(ioDispatcher) {
            try {
                work()
                SaveOutcome.Saved()
            } catch (_: CredentialVaultLockedException) {
                SaveOutcome.Refused("The credentials file stays locked, so nothing was changed")
            } catch (_: ArchiveDecryptionException) {
                SaveOutcome.Refused("That password doesn't open it")
            } catch (failed: RemoteStorageException) {
                SaveOutcome.Refused(failed.message.orEmpty())
            } catch (refused: IllegalArgumentException) {
                SaveOutcome.Refused(refused.message.orEmpty())
            }
        }
}
