package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.MissingSecretException
import com.moneymanager.apiimporter.nextNonce
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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
    fun `a JSON body carries the parameters and the signature of them sorted`() =
        runTest {
            // The example main's signer was checked against for Crypto.com's exchange.
            val strategy =
                apiStrategy(
                    """[{ "name": "private/get-trades", "path": "/private/get-trades", "method": "POST", "rules": $FETCH_ONLY,
                         "query": { "instrument_name": "BTC_USD" } }]""",
                    """{ "url": "https://api.crypto.example/exchange/v1", "json": { "params": "params" }, "auth": { "sign": {
                         "algorithm": "hmac-sha256", "message": ["{@name}1{@key}{@params}{@nonce}"],
                         "put": [{ "form": "id", "value": "1" }, { "form": "method", "value": "{@name}" },
                                 { "form": "api_key", "value": "{@key}" }, { "form": "nonce", "value": "{@nonce}" }],
                         "signature": { "form": "sig" } } } }""",
                )
            val server = FakeServer { _, _ -> ok("{}") }
            val at = Instant.fromEpochMilliseconds(1_600_000_000_000L)

            downloader(strategy, server, at, mapOf("api key" to "testkey", "api secret" to "testsecret")).download()

            val call = server.calls.single()
            assertEquals("https://api.crypto.example/exchange/v1/private/get-trades", call.url)
            assertEquals("application/json", call.contentType)
            assertEquals(
                Envelope(
                    id = "1",
                    method = "private/get-trades",
                    apiKey = "testkey",
                    nonce = "1600000000000",
                    sig = "319e600c3e701862bbb8671c3102f4f42ef466b6ccd335faa44091fd6069d005",
                    params = mapOf("instrument_name" to "BTC_USD"),
                ),
                Json.decodeFromString<Envelope>(checkNotNull(call.body)),
            )
        }

    @Serializable
    private data class Envelope(
        val id: String,
        val method: String,
        @SerialName("api_key")
        val apiKey: String,
        val nonce: String,
        val sig: String,
        val params: Map<String, String>,
    )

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

    @Test
    fun `a signature covers the path and a hash of the nonce and form`() =
        runTest {
            // The example in Kraken's documentation of signed requests, its form written in the order Kraken's is.
            val strategy =
                apiStrategy(
                    """[{ "name": "order", "path": "/0/private/AddOrder", "method": "POST", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://api.kraken.example", "auth": { "sign": {
                         "algorithm": "hmac-sha512", "secretIs": "base64", "encoding": "base64",
                         "message": ["{@path}", { "sha256": ["{@nonce}", "{@body}"] }],
                         "put": [{ "header": "API-Key", "value": "{@key}" }, { "form": "nonce", "value": "{@nonce}" },
                                 { "form": "ordertype", "value": "limit" }, { "form": "pair", "value": "XBTUSD" },
                                 { "form": "price", "value": "37500" }, { "form": "type", "value": "buy" },
                                 { "form": "volume", "value": "1.25" }],
                         "signature": { "header": "API-Sign" } } } }""",
                )
            val server = FakeServer { _, _ -> ok("{}") }
            val secret = "kQH5HW/8p1uGOVjbgWA7FunAmGO8lsSUXNsu3eow76sz84Q18fWxnyRzBHCd3pd5nE9qa99HAZtuZuj6F1huXg=="

            downloader(
                strategy,
                server,
                Instant.fromEpochMilliseconds(1_616_492_376_594L),
                mapOf("api key" to "key", "api secret" to secret),
            ).download()

            val call = server.calls.single()
            assertEquals("nonce=1616492376594&ordertype=limit&pair=XBTUSD&price=37500&type=buy&volume=1.25", call.body)
            assertEquals(
                "4/dpxb3iT4tp/ZCVEwSnEsLxx0bqyhLpdfOpc6fn7OR8+UClSV5n9E6aSS8MPtnRfp32bAb0nmbRn6H8ndwLUQ==",
                call.headers["API-Sign"],
            )
        }

    @Test
    fun `a signature and the headers it covers can all go in headers`() =
        runTest {
            // Bybit publishes the signed string but no signature: openssl's HMAC over that string.
            val strategy =
                apiStrategy(
                    """[{ "name": "orders", "path": "/v5/order/realtime", "rules": $FETCH_ONLY,
                         "query": { "category": "option", "symbol": "BTC-29JUL22-25000-C" } }]""",
                    """{ "url": "https://api.bybit.example", "auth": { "sign": {
                         "algorithm": "hmac-sha256", "message": ["{@nonce}{@key}5000{@query}"],
                         "put": [{ "header": "X-BAPI-API-KEY", "value": "{@key}" }, { "header": "X-BAPI-TIMESTAMP", "value": "{@nonce}" }],
                         "signature": { "header": "X-BAPI-SIGN" } } } }""",
                )
            val server = FakeServer { _, _ -> ok("{}") }
            val at = Instant.fromEpochMilliseconds(1_658_384_314_791L)

            downloader(strategy, server, at, mapOf("api key" to "XXXXXXXXXX", "api secret" to "YYYYYYYYYY")).download()

            val headers = server.calls.single().headers
            assertEquals("1658384314791", headers["X-BAPI-TIMESTAMP"])
            assertEquals("37813c67fafb3017e92354eb88f218e7e52a98f9f5eb74cfcf0b21f17edb143b", headers["X-BAPI-SIGN"])
        }

    @Test
    fun `an Ed25519 key signs the same bytes as openssl`() =
        runTest {
            // Revolut X's message, signed by `openssl pkeyutl -sign -rawin`: Ed25519 is deterministic.
            val strategy =
                apiStrategy(
                    """[{ "name": "transactions", "path": "/api/1.0/transactions", "rules": $FETCH_ONLY,
                         "query": { "start_date": "1697408000000", "end_date": "1700000000000", "types": "receive,send" } }]""",
                    """{ "url": "https://revx.revolut.example", "auth": { "sign": {
                         "algorithm": "ed25519", "encoding": "base64", "message": ["{@nonce}GET{@path}{@query}"],
                         "put": [{ "header": "X-Revx-Timestamp", "value": "{@nonce}" }],
                         "signature": { "header": "X-Revx-Signature" } } } }""",
                )
            val server = FakeServer { _, _ -> ok("{}") }
            val at = Instant.fromEpochMilliseconds(1_700_000_000_000L)

            downloader(strategy, server, at, mapOf("api key" to "revx-api-key", "api secret" to OPENSSL_ED25519_KEY)).download()

            assertEquals(
                "K6xcQ/7fVG/HDVBzCwH7LQxJClvSGQuGLm56JrGkv4yz76YoMlAA0xjEsGuUw6wbvXeLK8HKBs2/IYBqOII0Ag==",
                server.calls.single().headers["X-Revx-Signature"],
            )
        }

    @Test
    fun `a JWT signs as EdDSA when the key given is an Ed25519 one`() =
        runTest {
            val server = FakeServer { _, _ -> ok("{}") }

            downloader(detectingJwt(), server, now, mapOf("api key" to "key-1", "api secret" to ED25519_SEED_AND_PUBLIC_KEY)).download()

            val [header, claims, signature] = server.jwt()
            val urlSafe = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            assertEquals(JsonPrimitive("EdDSA"), (Json.parseToJsonElement(urlSafe.decode(header).decodeToString()) as JsonObject)["alg"])
            val verified =
                CryptographyProvider.Default
                    .get(EdDSA)
                    .publicKeyDecoder(EdDSA.Curve.Ed25519)
                    .decodeFromByteArray(EdDSA.PublicKey.Format.PEM, ED25519_PUBLIC_KEY.encodeToByteArray())
                    .signatureVerifier()
                    .tryVerifySignature("$header.$claims".encodeToByteArray(), urlSafe.decode(signature))
            assertTrue(verified)
        }

    @Test
    fun `a P-256 key is read however it was pasted`() =
        runTest {
            val generated =
                CryptographyProvider.Default
                    .get(ECDSA)
                    .keyPairGenerator(EC.Curve.P256)
                    .generateKey()
                    .privateKey
            val sec1 = generated.encodeToByteArray(EC.PrivateKey.Format.PEM.SEC1).decodeToString().trim()
            val pkcs8 = generated.encodeToByteArray(EC.PrivateKey.Format.PEM.Generic).decodeToString()

            for (pasted in listOf(sec1.replace("\n", " "), sec1.replace("\n", "\\n"), pkcs8)) {
                val server = FakeServer { _, _ -> ok("{}") }
                downloader(detectingJwt(), server, now, mapOf("api key" to "key-1", "api secret" to pasted)).download()
                val urlSafe = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
                val header = urlSafe.decode(server.jwt().first()).decodeToString()
                assertEquals(JsonPrimitive("ES256"), (Json.parseToJsonElement(header) as JsonObject)["alg"])
            }
        }

    @Test
    fun `a refused request is sent again with its challenge signed`() =
        runTest {
            val strategy =
                apiStrategy(
                    """[{ "name": "statements", "path": "/statements", "rules": $FETCH_ONLY }]""",
                    """{ "url": "https://bank.example", "auth": { "token": { "challenge": {} } } }""",
                )
            val server =
                FakeServer { _, before ->
                    if (before == 0) HttpReply(403, "{}", mapOf("x-2fa-approval" to "one-time-token-1234")) else ok("{}")
                }

            downloader(strategy, server, now, mapOf("token" to "t0k3n", "signing key" to RSA_KEY)).download()

            val answered = server.calls.last()
            assertEquals("one-time-token-1234", answered.headers["x-2fa-approval"])
            assertEquals(RSA_SIGNATURE, answered.headers["X-Signature"])
        }

    private fun detectingJwt() =
        apiStrategy(
            """[{ "name": "accounts", "path": "/v3/accounts", "rules": $FETCH_ONLY }]""",
            """{ "url": "https://api.coinbase.example", "auth": { "jwt": { "algorithm": "detect",
                 "header": { "kid": "{@key}" }, "claims": { "sub": "{@key}" } } } }""",
        )

    private fun FakeServer.jwt(): List<String> = checkNotNull(calls.single().headers["Authorization"]).removePrefix("Bearer ").split('.')
}

// A throwaway key from `openssl genpkey -algorithm ed25519`, as Revolut X has its users make one.
private const val OPENSSL_ED25519_KEY =
    """
    -----BEGIN PRIVATE KEY-----
    MC4CAQAwBQYDK2VwBCIEIC6gzUgayGbzZtlgniUJVCCqMl5V76qfGXpcLdGT/t66
    -----END PRIVATE KEY-----
    """

// A throwaway key as base64(seed + public key), the form Coinbase hands out, and its public half.
private const val ED25519_SEED_AND_PUBLIC_KEY =
    "uPvpIHImFauItUxvOq+emVi/EwsKdNL8yISl/9c12LJv9/6YFYwYdpoBlPtJeQD/esf3bC4FIcpgZNrObsjcWw=="
private const val ED25519_PUBLIC_KEY =
    """-----BEGIN PUBLIC KEY-----
MCowBQYDK2VwAyEAb/f+mBWMGHaaAZT7SXkA/3rH92wuBSHKYGTazm7I3Fs=
-----END PUBLIC KEY-----"""

// A throwaway RSA key and the JDK's SHA256withRSA of "one-time-token-1234" with it: PKCS#1 v1.5 is deterministic.
private const val RSA_KEY =
    """
    -----BEGIN PRIVATE KEY-----
    MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQCukyxWCE93lTFj
    2qc7DrZkz/D/JA2beLbs4HGDL4Lo4SsD+t35Iq87H4eVIdvFVVXnlaKbnrF1+vaW
    6XjLmMjoZpValrO11D3p51UwpsyrVhcchRqOWsZBxrkrUqign+U+cjApTaPYoUnJ
    c66mRFCi4lPyPV/DtQpt3PBXnzn6Yb062lKI1jSYfcXoPmZI5U9kOq5Ixn/kGbBC
    w3JphuU/GIeiF8/+PFT1Zwcjm/bd0etJc3fHfScy98uJfyQOiUxoWfdYGXfbmnuO
    LMwGd2E8xHLiNkQjspqrrFRSWJhzsieFZX7IieIdjkQuOSQ4qMvR0yUgwQ91OZco
    +JObVSHjAgMBAAECggEAAfF2cWC3Tbv16EgjS2d/BUFBS/3BPwVJd/qJmO269c+n
    1GwC84Z8z9oqfrD5SsmH4sOKI1RRYmBQRV7E7vM87UVTDUaXKoN5yvQ9wQRiS9fx
    +unKYWJGSa4mGoLZiKwu95J60cLg+4TUFu94NraU9TMyvwQK4FlQC+gFLtyBXzWZ
    jOUZMo2d3XSBq8+0ur2QgcpFms9iPWi5CHoKgb7HMYizHijtWb/JYi745AuU5vTS
    KxOf7T4aFjqBOktb5AukRFiwMkm4BcX7c64wxVQw1P18NKDgWs1MGc3v+PdpmK7X
    WOaGxmK0R/1YyMcHuqpWSU3fX7VBsj6pxqGrdF84+QKBgQD1YNaSBJl8UyKfUtst
    +IrqIN20n+HqC/ADCxNgE92qov5gCrakqk662Ladov6WYVkN32H6xAdNe+mWmESg
    YFiBxKZ5XgTqHFaLtnV3Ij0ftxLrLO5n7B0vj8uhIteqIdFAFWXCmvqnuTa0RHyg
    u3jTRIt1nSZr4fLC13Xmm9GqiwKBgQC2IboGeRKjMLJPtKm93Bf73HG3e0bTrhCb
    Eypf9s+tQLk++iY1yzHPdpOcNHlAAyYtov2o7P236Qe65AnYo0zucCF9/Dcvs67j
    2qYnQ7FWsJINuMLdjukl8OBAd3vSCW8xksjt3WFfso2vGg3AIWWt7kFOdHfuUmei
    NUewqw3JCQKBgQCGbNG/1rM7D9RU0jBu480+bFjo/fnmnTmUgTnRFbEHLRoMBXJ/
    jSlqZRTOESBFw/jkh68GkOOrSCn0rWBTN9Tk6pWEwcQReQrUqVV6uZAg0suTeN72
    obxvdOhKU2swsiwPXmmMDhkpT2cvpKFd8LZFjzSTb09AJN04bo8RkeVv9wKBgF3t
    SshnzArI5ExiuV8mkF/dMfAT7VThYcL3wVS4LiYFSQOHcgkv/0Ikvr9B+H3goeHL
    OtHRVo9v6AKj88f7f4M/5KXaWoOJQNpVOnbpXB1+9fOJo0UrnGVqsdvNQtfw8Z05
    O9If50W5CYSSBSFel9d5FcjmG6uWZ8epfo1HydYxAoGADV424LsNkgLuTrnRB8Ya
    ytYUTMpIOI9LWsIRwizkD65kBo56e40Rydk8aU9nTtl9FGK6QRoKkCV6QAB5qEKh
    AaHQ31dLBKcDP+0LlWH15k0G7ODgsrz52u2K0z35plTLMW+ON+VjobuwgW6EjMg0
    Dsx4HXBSwNkd/AcDYLS1v4U=
    -----END PRIVATE KEY-----
    """.trimIndent()

private const val RSA_SIGNATURE =
    "dAtGNwEnIX+Ya3UwCFaug1M0Bfh9MAVq4F8ssnv7XTQ7Mpzq9iNs2izpsimEiMhd" +
        "WeyZJIJzdF5OMB8GfDiV3pPYAhbUy+88GpaIjKi9YuH++BCJF4/g4mHt4GIIzO6l" +
        "R0QSGvaLZvoo9QE5r1RfX6M3+PKZSROlBbfTURWPhY2m8vTKD8L/czJiXs0oDvHL" +
        "WavIEES/mQzAM9ltceo8wHYOPgFD2NEnGaZ4hFcricVrT53dexV/WGOGcdlgHWmB" +
        "rNp7+sNQ6esnf3a1h9TS28WmVm/wsqVlZwH+SFlZOhtbVZXTWZjNWv97xduBbyk3" +
        "B1/I8+o6qdn6V7DQZuXhFQ=="
