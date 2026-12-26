@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.remotestorage.googledrive

import com.moneymanager.remotestorage.RemoteAuthException
import kotlinx.coroutines.test.runTest
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Signing in against a made-up Google: nothing here leaves the test. */
class BrowserGoogleAccessTokenSourceTest {
    @BeforeTest
    fun fake() = installMadeUpGoogle()

    @AfterTest
    fun restore() = removeMadeUpGoogle()

    @Test
    fun `signing in asks which account and keeps the token`() =
        runTest {
            val source = BrowserGoogleAccessTokenSource("made-up-client")
            assertFalse(source.isSignedIn())

            source.signIn()

            assertTrue(source.isSignedInWithRequiredScopes())
            assertEquals("made-up-1", source.accessToken())
            assertEquals("made-up-client select_account consent -", askedFor())
        }

    @Test
    fun `a lapsed token is granted again without a prompt for the same account`() =
        runTest {
            grantedFor(seconds = 1)
            val source = BrowserGoogleAccessTokenSource("made-up-client")
            source.signIn()
            grantedFor(seconds = 3600)

            val token = source.accessToken()

            assertEquals(token, source.accessToken())
            assertTrue(askedFor().endsWith("made-up-client none someone@example.com"), askedFor())
        }

    @Test
    fun `a closed popup fails the sign-in`() =
        runTest {
            closeThePopup()
            val source = BrowserGoogleAccessTokenSource("made-up-client")

            val failure = assertFailsWith<RemoteAuthException> { source.signIn() }

            assertEquals("Google sign-in failed: popup_closed", failure.message)
            assertFalse(source.isSignedIn())
        }

    @Test
    fun `signing out revokes the token and forgets it`() =
        runTest {
            val source = BrowserGoogleAccessTokenSource("made-up-client")
            source.signIn()

            source.signOut()

            assertNull(source.accessToken())
            assertEquals("made-up-1", revoked())
        }
}

private fun installMadeUpGoogle(): Unit =
    js(
        """{
        const made = { asked: [], revoked: "", seconds: 3600, closed: false, count: 0, fetch: globalThis.fetch };
        globalThis.__mmMadeUp = made;
        globalThis.google = { accounts: { oauth2: {
            initTokenClient: function (options) {
                return { requestAccessToken: function (request) {
                    made.asked.push(options.client_id + " " + request.prompt + " " + (options.hint || "-"));
                    if (made.closed) { options.error_callback({ type: "popup_closed" }); return; }
                    made.count += 1;
                    options.callback({ access_token: "made-up-" + made.count, expires_in: made.seconds, scope: options.scope });
                } };
            },
            revoke: function (token, done) { made.revoked = token; done(); }
        } } };
        globalThis.fetch = function () {
            return Promise.resolve(new Response('{"user":{"emailAddress":"someone@example.com"}}',
                { status: 200, headers: { "Content-Type": "application/json" } }));
        };
    }""",
    )

private fun removeMadeUpGoogle(): Unit =
    js(
        """{
        globalThis.fetch = globalThis.__mmMadeUp.fetch;
        delete globalThis.google;
        delete globalThis.__mmGoogleIdentity;
        delete globalThis.__mmMadeUp;
    }""",
    )

@Suppress("UnusedParameter")
private fun grantedFor(seconds: Int): Unit = js("{ globalThis.__mmMadeUp.seconds = seconds; }")

private fun closeThePopup(): Unit = js("{ globalThis.__mmMadeUp.closed = true; }")

private fun askedFor(): String = js("globalThis.__mmMadeUp.asked.join('; ')")

private fun revoked(): String = js("globalThis.__mmMadeUp.revoked")
