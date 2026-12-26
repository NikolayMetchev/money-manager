package com.moneymanager.remotestorage.googledrive.loopback

import com.moneymanager.browser.BrowserLaunchException
import com.moneymanager.browser.BrowserLauncher
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.remotestorage.NeedsPerson
import com.moneymanager.remotestorage.RemoteAuthException
import com.moneymanager.remotestorage.googledrive.DRIVE_FILE_SCOPE
import com.moneymanager.remotestorage.googledrive.GoogleAccessTokenSource
import com.moneymanager.remotestorage.googledrive.GoogleDriveAccountStore
import com.moneymanager.remotestorage.googledrive.GoogleDriveCredentials
import com.moneymanager.remotestorage.googledrive.GoogleOAuth
import com.moneymanager.remotestorage.googledrive.GoogleTokens
import com.moneymanager.remotestorage.googledrive.accessTokenExpiry
import com.moneymanager.remotestorage.isUnattended
import io.ktor.client.HttpClient
import kotlinx.coroutines.withContext

/**
 * The installed-app loopback OAuth [GoogleAccessTokenSource] (desktop and CLI), persisting a refresh token
 * in the credential vault via [GoogleDriveAccountStore]. The Drive [httpClient] is the Bearer-plugin client
 * built by the factory, which attaches the access token and silently refreshes it (via [oauth] + the stored
 * refresh token) on a 401. Android swaps in its own `AuthorizationClient` source instead.
 */
class LoopbackGoogleAccessTokenSource(
    private val credentials: GoogleDriveCredentials,
    private val accountStore: GoogleDriveAccountStore,
    private val browser: BrowserLauncher,
    private val oauth: GoogleOAuth,
    override val httpClient: HttpClient,
    private val scopes: List<String> = listOf(DRIVE_FILE_SCOPE),
) : GoogleAccessTokenSource {
    override suspend fun isSignedIn(): Boolean = accountStore.refreshToken(credentials.clientId) != null

    override suspend fun isSignedInWithRequiredScopes(): Boolean =
        isSignedIn() && accountStore.grantedScopes(credentials.clientId).containsAll(scopes)

    override suspend fun signIn() {
        performLoopbackSignIn(credentials, accountStore, browser, oauth, scopes)
    }

    override suspend fun signOut() {
        accountStore.clear(credentials.clientId)
    }

    override suspend fun accessToken(): String? = accountStore.accessToken(credentials.clientId)?.token

    override suspend fun accessTokenExpiresAtEpochMs(): Long? = accountStore.accessToken(credentials.clientId)?.expiresAtMillis
}

/**
 * The installed-app loopback consent flow: opens the browser, waits for the redirect, exchanges the
 * code, and persists the refresh/access tokens and granted scopes. Shared between the explicit
 * [LoopbackGoogleAccessTokenSource.signIn] and the Bearer client's expired-refresh-token fallback, so a
 * dead refresh token re-runs the same consent instead of surfacing an error. Returns the new tokens.
 */
internal suspend fun performLoopbackSignIn(
    credentials: GoogleDriveCredentials,
    accountStore: GoogleDriveAccountStore,
    browser: BrowserLauncher,
    oauth: GoogleOAuth,
    scopes: List<String>,
): GoogleTokens =
    withContext(ioDispatcher) {
        if (isUnattended()) throw NeedsPerson(NeedsPerson.What.SIGN_IN)
        LoopbackRedirectReceiver.bind().use { receiver ->
            val state = oauth.newState()
            try {
                browser.open(oauth.consentUrl(credentials.clientId, receiver.redirectUri, state, scopes))
            } catch (e: BrowserLaunchException) {
                throw RemoteAuthException(e.message.orEmpty(), e)
            }
            val code = receiver.awaitCode(state)
            val tokens = oauth.exchangeCode(credentials, code, receiver.redirectUri)
            val refreshToken =
                tokens.refreshToken
                    ?: throw RemoteAuthException(
                        "Google did not return a refresh token. Remove Money Manager from your Google " +
                            "account's third-party access and connect again.",
                    )
            accountStore.saveSignIn(credentials.clientId, refreshToken, scopes.toSet())
            accountStore.saveAccessToken(credentials.clientId, tokens.accessToken, accessTokenExpiry(tokens.expiresInSeconds))
            tokens
        }
    }
