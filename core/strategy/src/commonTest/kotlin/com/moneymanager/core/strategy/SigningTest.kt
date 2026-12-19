package com.moneymanager.core.strategy

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

class SigningTest {
    private val now = Instant.fromEpochMilliseconds(1_499_827_319_559L)

    @Test
    fun `a nonce follows the clock but always goes up`() {
        assertEquals(1_700_000_000_000L, nextNonce(last = 0L, now = 1_700_000_000_000L))
        assertEquals(1_700_000_001_500L, nextNonce(last = 1_700_000_000_000L, now = 1_700_000_001_500L))
        assertEquals(1_700_000_000_001L, nextNonce(last = 1_700_000_000_000L, now = 1_700_000_000_000L))
        assertEquals(1_700_000_000_001L, nextNonce(last = 1_700_000_000_000L, now = 1_699_999_999_000L))
    }

    @Test
    fun `a signed request carries the signature of what it asks`() =
        runTest {
            // The example in Binance's documentation of signed requests.
            val strategy =
                apiStrategy(
                    """[{ "name": "order", "path": "/api/v3/order", "method": "POST", "rules": $FETCH_ONLY,
                         "query": { "symbol": "LTCBTC", "side": "BUY", "type": "LIMIT", "timeInForce": "GTC", "quantity": "1",
                                    "price": "0.1", "recvWindow": "5000" } }]""",
                    """{ "url": "https://api.binance.example", "auth": { "sign": {
                         "algorithm": "hmac-sha256", "message": ["{@query}"],
                         "put": [{ "header": "X-MBX-APIKEY", "value": "{@key}" }, { "query": "timestamp", "value": "{@millis}" }],
                         "signature": { "query": "signature" } } } }""",
                )
            val server = FakeServer { _, _ -> ok("{}") }
            val secrets =
                mapOf(
                    "api key" to "vmPUZE6mv9SD5VNHk4HlWFsOr6aKE2zvsw0MuIgwCIPy6utIco14y7Ju91duEh8A",
                    "api secret" to "NhqPtmdSJYdKjVHjA7PZj4Mge3R5YNiP1e3UZjInClVN65XAbvqqM6A7H5fATj0j",
                )

            val download = downloader(strategy, server, now, secrets).download()

            val call = server.calls.single()
            assertEquals("1499827319559", call.parameter("timestamp"))
            assertEquals("c8db56825ae71d6d79447849e617115f4a920fa2acdcab2b053c4b2838bd6b71", call.parameter("signature"))
            assertEquals(secrets["api key"], call.headers["X-MBX-APIKEY"])
            val kept = download.exchanges.single()
            assertTrue("signature" !in kept.url && "timestamp" !in kept.url, "what signing adds isn't kept: ${kept.url}")
            assertTrue(kept.headers.isEmpty())
        }

    @Test
    fun `a token goes in a header and a missing one says which`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "accounts", "path": "/accounts", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://api.example", "auth": { "token": {} } }""",
                )
            val server = FakeServer { _, _ -> ok("{}") }

            downloader(strategy, server, now, mapOf("token" to "t0k3n")).download()

            assertEquals("Bearer t0k3n", server.calls.single().headers["Authorization"])
            val missing = assertFailsWith<MissingSecretException> { downloader(strategy, server, now).download() }
            assertEquals("token", missing.name)
        }

    @Test
    fun `an id and a secret are exchanged for a token which is used until it runs out`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "a", "path": "/a", "rules": $FETCH_ONLY }, { "name": "b", "path": "/b", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://api.example", "auth": { "exchange": { "url": "/oauth2/token" } } }""",
                )
            val server =
                FakeServer { call, _ ->
                    if (call.url.endsWith("/oauth2/token")) ok("""{ "access_token": "fresh", "expires_in": 32400 }""") else ok("{}")
                }

            downloader(strategy, server, now, mapOf("client id" to "id", "client secret" to "secret")).download()

            assertEquals(listOf("/oauth2/token", "/a", "/b"), server.calls.map { it.url.substringAfter("api.example") })
            val exchange = server.calls.first()
            assertEquals("Basic " + Base64.encode("id:secret".encodeToByteArray()), exchange.headers["Authorization"])
            assertEquals("grant_type=client_credentials", exchange.body)
            assertTrue(server.calls.drop(1).all { it.headers["Authorization"] == "Bearer fresh" })
        }

    @Test
    fun `a JWT is signed with the key and says what it is for`() =
        runTest {
            val keys =
                CryptographyProvider.Default
                    .get(ECDSA)
                    .keyPairGenerator(EC.Curve.P256)
                    .generateKey()
            val pem = keys.privateKey.encodeToByteArray(EC.PrivateKey.Format.PEM.SEC1).decodeToString()
            val strategy =
                apiStrategy(
                    """[{ "name": "accounts", "path": "/v3/accounts", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://api.coinbase.example", "auth": { "jwt": { "algorithm": "es256",
                         "header": { "kid": "{@key}" },
                         "claims": { "sub": "{@key}", "nbf": "{@seconds}", "uri": "{@method} {@host}{@path}" } } } }""",
                )
            val server = FakeServer { _, _ -> ok("{}") }

            downloader(strategy, server, now, mapOf("api key" to "organizations/1/apiKeys/2", "api secret" to pem.replace("\n", "\\n")))
                .download()

            val [header, claims, signature] =
                checkNotNull(server.calls.single().headers["Authorization"])
                    .removePrefix("Bearer ")
                    .split('.')
            val urlSafe = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            val decodedHeader = Json.parseToJsonElement(urlSafe.decode(header).decodeToString()) as JsonObject
            val decodedClaims = Json.parseToJsonElement(urlSafe.decode(claims).decodeToString()) as JsonObject
            assertEquals(JsonPrimitive("ES256"), decodedHeader["alg"])
            assertEquals(JsonPrimitive("organizations/1/apiKeys/2"), decodedHeader["kid"])
            assertEquals(JsonPrimitive(1_499_827_319L), decodedClaims["nbf"])
            assertEquals(JsonPrimitive("GET api.coinbase.example/v3/accounts"), decodedClaims["uri"])
            val verified =
                keys.publicKey
                    .signatureVerifier(SHA256, ECDSA.SignatureFormat.RAW)
                    .tryVerifySignature("$header.$claims".encodeToByteArray(), urlSafe.decode(signature))
            assertTrue(verified)
        }
}
