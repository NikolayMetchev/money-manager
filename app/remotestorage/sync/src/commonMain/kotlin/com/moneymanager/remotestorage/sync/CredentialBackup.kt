package com.moneymanager.remotestorage.sync

import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.remotestorage.NeedsPerson
import com.moneymanager.remotestorage.RemoteAuthException
import com.moneymanager.remotestorage.RemoteFile
import com.moneymanager.remotestorage.RemoteStorageProvider
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.isUnattended
import com.moneymanager.remotestorage.unattended
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.seconds

/** Where the backup of the credentials file stands. */
sealed interface BackupState {
    data object Off : BackupState

    /** Not compared yet: nothing is compared while the file is locked. */
    data object Waiting : BackupState

    data object Working : BackupState

    /** The file here and the backup match. [joined] says that both had changed, so they were put together. */
    data class UpToDate(
        val joined: Boolean = false,
    ) : BackupState

    /** The backup has another password, which is needed to join the two. [wrong] says one was tried. */
    data class NeedsPassword(
        val wrong: Boolean = false,
    ) : BackupState

    data class NeedsSignIn(
        val why: String,
    ) : BackupState

    data class Failed(
        val why: String,
    ) : BackupState
}

/**
 * The credentials file backed up in the cloud, once a person turns that on. The file is already encrypted, so its bytes are
 * sent as they are and open with the same password.
 *
 * The side that changed since the last time wins. When both changed, or this device has never seen a backup that is there,
 * the two are joined ([com.moneymanager.credentialvault.CredentialBundle.mergedWith]) and the result is sent. A backup is
 * named after the file, so devices whose files have the same name share one.
 */
class CredentialBackup(
    private val vault: CredentialVault,
    private val providers: RemoteStorageProviderFactory,
    private val settings: LocalSettings,
) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(if (account() == null) BackupState.Off else BackupState.Waiting)
    val state: StateFlow<BackupState> = mutableState.asStateFlow()

    /** Signs in to [account], remembers it, and backs the file up to it. */
    suspend fun turnOn(account: CloudAccount) {
        signedIn(account)
        settings.putString(KEY_PROVIDER, account.providerId)
        account.config?.let { settings.putString(KEY_CONFIG, it) } ?: settings.remove(KEY_CONFIG)
        mutableState.value = BackupState.Waiting
        sync()
    }

    /** Stops backing up. The file here and the copy in the cloud both stay. */
    suspend fun turnOff() {
        mutex.withLock {
            settings.remove(KEY_PROVIDER)
            settings.remove(KEY_CONFIG)
            mutableState.value = BackupState.Off
        }
    }

    suspend fun signInAgain() {
        val account = account() ?: return
        providers.create(account.providerId, account.config, FOLDER).signIn()
        sync()
    }

    /**
     * Compares the unlocked file with its backup, and nothing otherwise. [theirPassword] answers
     * [BackupState.NeedsPassword]. What goes wrong is told by [state].
     */
    suspend fun sync(theirPassword: String? = null) {
        mutex.withLock {
            val account = account() ?: return
            val path = (vault.state.value as? VaultState.Unlocked)?.path ?: return
            val before = mutableState.value
            mutableState.value = BackupState.Working
            mutableState.value =
                runCatchingCancellable { compare(account, path, theirPassword) }
                    .fold(
                        onSuccess = { done ->
                            // A second look right after joining finds nothing to do, and mustn't forget that they were joined.
                            if (done == Done.NOTHING && before is BackupState.UpToDate) {
                                before
                            } else {
                                BackupState.UpToDate(joined = done == Done.JOINED)
                            }
                        },
                        onFailure = { failure(it, theirPassword != null) },
                    )
        }
    }

    /** Syncs whenever the file is unlocked and after every change to it, asking a person nothing. Never returns. */
    @OptIn(FlowPreview::class)
    suspend fun keepUp() {
        vault.state
            // Locked stays in until after the comparison, so that unlocking again syncs again.
            .map { it as? VaultState.Unlocked }
            .distinctUntilChanged()
            .filterNotNull()
            // Several secrets are often saved at once, such as a key and its secret: send them once.
            .debounce(SETTLE)
            .collect { unattended { sync() } }
    }

    private fun failure(
        cause: Throwable,
        passwordTried: Boolean,
    ): BackupState =
        when (cause) {
            is ArchiveDecryptionException -> BackupState.NeedsPassword(wrong = passwordTried)
            is CredentialVaultLockedException -> BackupState.Waiting
            is NeedsPerson -> BackupState.NeedsSignIn("Sign in to back the file up")
            is RemoteAuthException -> BackupState.NeedsSignIn(cause.message ?: "The sign-in is no longer accepted")
            else -> BackupState.Failed(cause.message ?: "The backup failed")
        }

    private enum class Done {
        NOTHING,
        SENT,
        TAKEN,
        JOINED,
    }

    private suspend fun compare(
        account: CloudAccount,
        path: String,
        theirPassword: String?,
    ): Done {
        val provider = signedIn(account)
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val baseline = baseline(path)
        val remote = baseline?.let { provider.stat(it.fileId) } ?: provider.list().firstOrNull { it.name == name }
        val local = vault.encryptedBytes() ?: return Done.NOTHING
        if (remote == null) {
            remember(path, provider.upload(null, name, local), local)
            return Done.SENT
        }
        // What was remembered of another file, such as one since deleted, says nothing about this one.
        val known = baseline?.takeIf { it.fileId == remote.id }
        val changedHere = known == null || known.hash != hash(local)
        // A cloud that names no revisions can only be looked into.
        val changedThere = known == null || remote.revisionId == null || remote.revisionId != known.revision
        return when {
            changedThere -> {
                // Passing what was read makes a secret saved during the download join rather than be replaced.
                val applied = vault.applyRemote(provider.download(remote.id), theirPassword, merge = changedHere, expectedLocal = local)
                if (applied.merged) {
                    remember(path, provider.upload(remote.id, name, applied.fileBytes), applied.fileBytes)
                    Done.JOINED
                } else {
                    remember(path, remote, applied.fileBytes)
                    Done.TAKEN
                }
            }

            changedHere -> {
                remember(path, provider.upload(remote.id, name, local), local)
                Done.SENT
            }

            else -> {
                Done.NOTHING
            }
        }
    }

    private suspend fun signedIn(account: CloudAccount): RemoteStorageProvider {
        val provider = providers.create(account.providerId, account.config, FOLDER)
        if (!provider.isSignedIn()) {
            if (isUnattended()) throw NeedsPerson(NeedsPerson.What.SIGN_IN)
            provider.signIn()
        }
        return provider
    }

    private fun account(): CloudAccount? = settings.getString(KEY_PROVIDER)?.let { CloudAccount(it, settings.getString(KEY_CONFIG)) }

    /** What the file and its backup were when they last matched. */
    private class Baseline(
        val fileId: String,
        val revision: String?,
        val hash: String,
    )

    private fun baseline(path: String): Baseline? {
        val parts = settings.getString(baselineKey(path))?.split(SEPARATOR) ?: return null
        if (parts.size != BASELINE_PARTS) return null
        val [fileId, revision, hash] = parts
        return Baseline(fileId, revision.ifEmpty { null }, hash)
    }

    private fun remember(
        path: String,
        remote: RemoteFile,
        bytes: ByteArray,
    ) {
        val parts = listOf(remote.id, remote.revisionId.orEmpty(), hash(bytes))
        // Left out if it can't be read back, or would break the settings file: that only makes the next time join the two.
        if (parts.any { part -> SEPARATOR in part || part.any { it < ' ' } }) return
        settings.putString(baselineKey(path), parts.joinToString(SEPARATOR))
    }

    // Hashed: a path easily passes the 80 characters that a preference key may have.
    private fun baselineKey(path: String): String = "credentialSync.baseline." + hash(path.encodeToByteArray())

    private companion object {
        // The old app's names, so that a backup that was on stays on.
        const val KEY_PROVIDER = "credentialSync.providerId"
        const val KEY_CONFIG = "credentialSync.providerConfig"
        const val FOLDER = "Credentials"

        const val SEPARATOR = "|"
        const val BASELINE_PARTS = 3
        val SETTLE = 2.seconds
    }
}

private const val FNV_OFFSET_BASIS = -3750763034362895579L
private const val FNV_PRIME = 1099511628211L
private const val UNSIGNED_BYTE = 0xFFL
private const val HEX = 16

/** FNV-1a, which tells the same bytes on every platform and run. Not a safeguard: the file is encrypted. */
private fun hash(bytes: ByteArray): String {
    var hash = FNV_OFFSET_BASIS
    for (byte in bytes) {
        hash = hash xor (byte.toLong() and UNSIGNED_BYTE)
        hash *= FNV_PRIME
    }
    return hash.toULong().toString(HEX)
}
