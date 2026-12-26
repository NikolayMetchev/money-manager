package com.moneymanager.remotestorage.googledrive

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.StoredGoogleAccount
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.bundleOrNull
import com.moneymanager.remotestorage.NeedsPerson
import com.moneymanager.remotestorage.isUnattended
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/** A cached OAuth access token and the epoch-millis instant it expires. */
data class StoredAccessToken(
    val token: String,
    val expiresAtMillis: Long,
) {
    override fun toString(): String = "StoredAccessToken(token=<redacted>, expiresAtMillis=$expiresAtMillis)"
}

/** An access token remembered together with the refresh token it was minted from (the key holds the vault file). */
private class CachedAccessToken(
    val clientId: String,
    val refreshToken: String,
    val token: StoredAccessToken,
)

// Access tokens live for an hour, so they are cached for this process only rather than written to the
// vault; a new run spends one refresh call instead of re-encrypting the vault every hour. Process-wide
// because providers (and so stores) are rebuilt per call. Each entry only counts while the vault is
// unlocked on the same file and still holds the refresh token it came from, so locking, switching to a
// database with another vault, or re-consenting invalidates it.
private val accessTokens = mutableMapOf<String, CachedAccessToken>()
private val accessTokensLock = Mutex()

/**
 * Google OAuth tokens per OAuth client id. The long-lived **refresh token** and its granted scopes live
 * in the encrypted [vault] (outside any database, so a wiped or cloud-hydrated database keeps its
 * Google sign-in); reading them may prompt the user to unlock the vault, unless the call is unattended. The short-lived **access
 * token** is cached in memory only.
 *
 * One token set per OAuth client means re-using the same client across databases shares the Google
 * account, while different clients (e.g. a second account) get their own tokens.
 */
class GoogleDriveAccountStore(
    private val vault: CredentialVault,
    private val clock: Clock = Clock.System,
) {
    suspend fun refreshToken(clientId: String): String? = account(clientId)?.refreshToken

    /** The OAuth scopes most recently granted for [clientId] (empty if never signed in). */
    suspend fun grantedScopes(clientId: String): Set<String> = account(clientId)?.grantedScopes.orEmpty()

    /** Records a completed interactive sign-in: the refresh token and the scopes it was granted for. */
    suspend fun saveSignIn(
        clientId: String,
        refreshToken: String,
        grantedScopes: Set<String>,
    ) {
        val signedInAt = clock.now().toEpochMilliseconds()
        vault.update(REASON) { it.withGoogleAccount(StoredGoogleAccount(clientId, refreshToken, grantedScopes, signedInAt)) }
    }

    suspend fun accessToken(clientId: String): StoredAccessToken? {
        val [path, refreshToken] = currentGrant(clientId) ?: return null
        return accessTokensLock.withLock { accessTokens[cacheKey(path, clientId)] }?.takeIf { it.refreshToken == refreshToken }?.token
    }

    suspend fun saveAccessToken(
        clientId: String,
        token: String,
        expiresAtMillis: Long,
    ) {
        val [path, refreshToken] = currentGrant(clientId) ?: return
        val cached = CachedAccessToken(clientId, refreshToken, StoredAccessToken(token, expiresAtMillis))
        accessTokensLock.withLock { accessTokens[cacheKey(path, clientId)] = cached }
    }

    suspend fun clearAccessToken(clientId: String) {
        accessTokensLock.withLock { accessTokens.values.removeAll { it.clientId == clientId } }
    }

    // The unlocked vault's file and refresh token for [clientId], or null when locked or not signed in.
    private fun currentGrant(clientId: String): Pair<String, String>? {
        val unlocked = vault.state.value as? VaultState.Unlocked ?: return null
        val refreshToken = unlocked.bundle.googleAccount(clientId)?.refreshToken ?: return null
        return unlocked.path to refreshToken
    }

    private fun cacheKey(
        vaultPath: String,
        clientId: String,
    ) = "$vaultPath\u0000$clientId"

    suspend fun clear(clientId: String) {
        clearAccessToken(clientId)
        val deletedAt = clock.now().toEpochMilliseconds()
        vault.update(REASON) { it.withoutGoogleAccount(clientId, deletedAt) }
    }

    private suspend fun account(clientId: String): StoredGoogleAccount? {
        if (!isUnattended()) return vault.requireUnlocked(REASON).googleAccount(clientId)
        // Locked, the file may hold a sign-in. With no file there is none.
        if (vault.state.value is VaultState.Locked) throw NeedsPerson(NeedsPerson.What.CREDENTIALS_PASSWORD)
        return vault.bundleOrNull()?.googleAccount(clientId)
    }

    private companion object {
        const val REASON = "Connect to Google Drive"
    }
}
