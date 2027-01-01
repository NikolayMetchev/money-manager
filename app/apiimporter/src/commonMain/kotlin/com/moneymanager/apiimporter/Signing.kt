package com.moneymanager.apiimporter

import com.moneymanager.csvimporter.Compiled
import com.moneymanager.csvimporter.Evaluation
import com.moneymanager.csvimporter.Item
import com.moneymanager.csvimporter.ItemRow
import com.moneymanager.csvimporter.Segment
import com.moneymanager.csvimporter.ServerNotAllowedException
import com.moneymanager.csvimporter.segments
import com.moneymanager.csvimporter.serverOf
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.rules.Auth
import com.moneymanager.domain.model.rules.Encoding
import com.moneymanager.domain.model.rules.ExchangeAuth
import com.moneymanager.domain.model.rules.JsonBody
import com.moneymanager.domain.model.rules.JwtAlgorithm
import com.moneymanager.domain.model.rules.JwtAuth
import com.moneymanager.domain.model.rules.Placement
import com.moneymanager.domain.model.rules.SignAlgorithm
import com.moneymanager.domain.model.rules.SignAuth
import com.moneymanager.domain.model.rules.SignPart
import com.moneymanager.domain.model.rules.Value
import dev.whyoleg.cryptography.CryptographyAlgorithmId
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.Digest
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.RSA
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.algorithms.SHA512
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A request before it is signed: the parts a signature can cover, in the order they are sent. */
internal class Unsigned(
    val method: String,
    val server: String,
    val path: String,
    val query: List<Pair<String, String>>,
    val form: List<Pair<String, String>>,
    val headers: Map<String, String>,
    val name: String = "",
    val json: JsonBody? = null,
    val signed: Boolean = true,
    val formParameters: Boolean = false,
) {
    /** Where it goes, with its query, as it is kept: without anything signing adds. */
    val url: String get() = withQuery(server + path, query)
}

/** Proves who each request is from, with the person's [secrets], which never leave it. */
internal class Signer(
    private val auth: Auth,
    private val secrets: Map<String, String>,
    private val http: HttpTransport,
    private val server: String,
    private val clock: () -> Instant,
    /** The only servers a secret is ever sent to. */
    private val allowed: Set<String>,
) {
    private var lastNonce = 0L

    /** Requests are signed one at a time, so that a token or the server's time is only asked for once. */
    private val signing = Mutex()

    /** What was last signed, readably, and every secret value made or used, by the name to show in its place. */
    var signedText: String? = null
        private set
    val concealed = mutableMapOf<String, String>()
    private var timeOffset: Duration? = null
    private var token: String? = null
    private var tokenUntil: Instant = Instant.DISTANT_PAST

    private fun secret(name: String): String {
        val value = secrets[name]?.takeIf { it.isNotBlank() } ?: throw MissingSecretException(name)
        concealed[value] = name
        return value
    }

    /** Throws rather than let anything secret go to [url]. */
    private fun requireAllowed(url: String) {
        val server = serverOf(url)
        if (server == null || server !in allowed) throw ServerNotAllowedException(server ?: url.substringBefore('?'))
    }

    suspend fun sign(request: Unsigned): HttpCall = signing.withLock { signed(request) }

    private suspend fun signed(request: Unsigned): HttpCall {
        val headers = request.headers.toMutableMap()
        val query = if (request.json == null && !request.formParameters) request.query.toMutableList() else mutableListOf()
        val form = (request.form + if (request.formParameters) request.query else emptyList()).toMutableList()
        signedText = null
        if (request.signed && auth.secrets.isNotEmpty()) {
            requireAllowed(request.server + request.path)
            auth.token?.let { headers[it.header] = it.prefix + secret(it.secret) }
            auth.exchange?.let { headers["Authorization"] = "Bearer " + exchangedToken(it) }
            auth.sign?.let { sign(it, request, headers, query, form) }
            auth.jwt?.let { headers["Authorization"] = "Bearer " + jwt(it, request) }
        }
        val json = request.json
        val body =
            if (json != null) {
                jsonBody(json, request.query, form)
            } else {
                form.takeIf { request.form.isNotEmpty() || it.isNotEmpty() }?.let { encode(it) }
            }
        return HttpCall(
            request.method,
            withQuery(request.server + request.path, query),
            headers,
            body,
            body?.let { if (json != null) JSON else FORM },
        )
    }

    /** The call again, with the server's challenge signed, if it asked for that. */
    suspend fun answer(
        request: Unsigned,
        call: HttpCall,
        reply: HttpReply,
    ): HttpCall? {
        // A request that carries nothing secret never signs what its server asks: that would sign for anybody.
        if (!request.signed) return null
        val challenge = auth.token?.challenge ?: return null
        val asked = reply.headers[challenge.header.lowercase()]?.takeIf { it.isNotBlank() } ?: return null
        requireAllowed(call.url)
        signedText = asked
        val key =
            CryptographyProvider.Default
                .get(RSA.PKCS1)
                .privateKeyDecoder(SHA256)
                .decodeFromByteArray(RSA.PrivateKey.Format.PEM.Generic, normalizePem(secret(challenge.key)).encodeToByteArray())
        val signature = Base64.encode(key.signatureGenerator().generateSignature(asked.encodeToByteArray()))
        concealed[signature] = "signature"
        return HttpCall(
            call.method,
            call.url,
            call.headers + (challenge.header to asked) + (challenge.signature to signature),
            call.body,
            call.contentType,
        )
    }

    private fun nonce(): Long {
        lastNonce = nextNonce(lastNonce, clock().toEpochMilliseconds())
        return lastNonce
    }

    private suspend fun exchangedToken(exchange: ExchangeAuth): String {
        val now = clock()
        token?.takeIf { now < tokenUntil }?.let { return it }
        val url = if (exchange.url.startsWith("http")) exchange.url else server + exchange.url
        requireAllowed(url)
        val basic = Base64.encode((secret(exchange.id) + ":" + secret(exchange.secret)).encodeToByteArray())
        concealed[basic] = "${exchange.id} and ${exchange.secret}"
        val reply = http.send(HttpCall("POST", url, mapOf("Authorization" to "Basic $basic"), encode(exchange.form.toList()), FORM))
        val json = runCatching { Json.parseToJsonElement(reply.body) }.getOrNull()
        val read = { template: String ->
            json?.let { Evaluation(ItemRow(Item(it)), emptyMap(), Compiled()).text(Value.Text(template))?.value }
        }
        // OAuth says why in error_description. Any other body could be a whole web page, so it stays out of the message.
        require(reply.status in OK && json != null) {
            "The server refused the id and secret (HTTP ${reply.status})" + read("{error_description}")?.let { ": $it" }.orEmpty()
        }

        @Suppress("RedundantRequireNotNullCall") // The token field can be missing.
        val got = requireNotNull(read(exchange.token)) { "The server gave no token" }
        val lasts = read(exchange.expires)?.toLongOrNull() ?: DEFAULT_TOKEN_SECONDS
        token = got
        concealed[got] = "token"
        tokenUntil = now + (lasts - TOKEN_MARGIN_SECONDS).coerceAtLeast(0).seconds
        return got
    }

    private suspend fun sign(
        sign: SignAuth,
        request: Unsigned,
        headers: MutableMap<String, String>,
        query: MutableList<Pair<String, String>>,
        form: MutableList<Pair<String, String>>,
    ) {
        val now = signingTime(sign)
        val values =
            mutableMapOf(
                "@key" to secret(sign.key),
                "@nonce" to nonce().toString(),
                "@millis" to now.toEpochMilliseconds().toString(),
                "@seconds" to now.epochSeconds.toString(),
                "@method" to request.method.uppercase(),
                "@path" to request.path,
                "@name" to request.name,
            )
        for (placed in sign.put) place(placed.placement, fill(placed.value, values), headers, query, form)
        val params = if (request.json == null) query else request.query
        values["@query"] = encode(query)
        values["@body"] = request.json?.let { jsonBody(it, request.query, form) } ?: encode(form)
        values["@params"] = params.sortedBy { it.first }.joinToString("") { [name, value] -> name + value }
        val message = sign.message.flatMap { part(it, values).asIterable() }.toByteArray()
        signedText = sign.message.joinToString("") { readable(it, values) }
        val signature = signature(sign, message)
        val written = if (sign.encoding == Encoding.BASE64) Base64.encode(signature) else signature.toHex()
        concealed[written] = "signature"
        place(sign.signature, written, headers, query, form)
    }

    private suspend fun signingTime(sign: SignAuth): Instant {
        val endpoint = sign.serverTime ?: return clock()
        val offset =
            timeOffset ?: run {
                val before = clock()
                val reply = http.send(HttpCall("GET", server + endpoint.path))
                val after = clock()
                require(reply.status in OK) { "The server's clock could not be read" }
                val json = Json.parseToJsonElement(reply.body)
                val time = Evaluation(ItemRow(Item(json)), emptyMap(), Compiled()).time(endpoint.read)?.value as? EventTime.Exact
                requireNotNull(time) { "The server's clock did not give a time" }
                (time.instant - (before + (after - before) / 2)).also { timeOffset = it }
            }
        return clock() + offset
    }

    private suspend fun part(
        part: SignPart,
        values: Map<String, String>,
    ): ByteArray =
        when (part) {
            is SignPart.Text -> fill(part.template, values).encodeToByteArray()
            is SignPart.Sha256 -> hash(SHA256, part.parts.flatMap { part(it, values).asIterable() }.toByteArray())
        }

    private fun readable(
        part: SignPart,
        values: Map<String, String>,
    ): String =
        when (part) {
            is SignPart.Text -> fill(part.template, values)
            is SignPart.Sha256 -> "sha256(" + part.parts.joinToString("") { readable(it, values) } + ")"
        }

    private suspend fun signature(
        sign: SignAuth,
        message: ByteArray,
    ): ByteArray {
        val secret = secret(sign.secret)
        val bytes = if (sign.secretIs == Encoding.BASE64) Base64.decode(secret.trim()) else secret.encodeToByteArray()
        return when (sign.algorithm) {
            SignAlgorithm.HMAC_SHA256 -> hmac(SHA256, bytes, message)
            SignAlgorithm.HMAC_SHA512 -> hmac(SHA512, bytes, message)
            SignAlgorithm.ED25519 -> ed25519Key(secret).signatureGenerator().generateSignature(message)
        }
    }

    private suspend fun jwt(
        jwt: JwtAuth,
        request: Unsigned,
    ): String {
        val now = clock()
        val values =
            mapOf(
                "@key" to secret(jwt.key),
                "@nonce" to CryptographyRandom.nextBytes(NONCE_BYTES).toHex(),
                "@seconds" to now.epochSeconds.toString(),
                "@expires" to (now.epochSeconds + JWT_SECONDS).toString(),
                "@method" to request.method.uppercase(),
                "@path" to request.path,
                "@host" to request.server.substringAfter("://").substringBefore('/'),
            )
        val key = secret(jwt.secret)
        val selected = if (jwt.algorithm == JwtAlgorithm.DETECT) jwtAlgorithm(key) else jwt.algorithm
        val algorithm = if (selected == JwtAlgorithm.ES256) "ES256" else "EdDSA"
        val header = document(mapOf("alg" to algorithm, "typ" to "JWT") + jwt.header.mapValues { fill(it.value, values) })
        val claims = document(jwt.claims.mapValues { fill(it.value, values) })
        val signed = base64Url(header) + "." + base64Url(claims)
        val signature =
            when (selected) {
                JwtAlgorithm.ES256 -> {
                    p256Key(key)
                        .signatureGenerator(SHA256, ECDSA.SignatureFormat.RAW)
                        .generateSignature(signed.encodeToByteArray())
                }

                JwtAlgorithm.ED25519 -> {
                    ed25519Key(key).signatureGenerator().generateSignature(signed.encodeToByteArray())
                }

                JwtAlgorithm.DETECT -> {
                    error("Signing algorithm must be selected")
                }
            }
        signedText = signed
        val document = signed + "." + URL_BASE64.encode(signature)
        concealed[document] = "signed document"
        return document
    }

    /** A claim that reads as a whole number is written as one. */
    private fun document(values: Map<String, String>): String =
        JsonObject(values.mapValues { [_, value] -> value.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value) })
            .toString()
}

/** The current time in milliseconds, but always more than [last], however the clock moves. */
fun nextNonce(
    last: Long,
    now: Long,
): Long = maxOf(now, last + 1)

/** The person hasn't supplied the secret called [name]. */
class MissingSecretException(
    val name: String,
) : IllegalStateException("The secret \"$name\" is missing")

private fun place(
    placement: Placement,
    value: String,
    headers: MutableMap<String, String>,
    query: MutableList<Pair<String, String>>,
    form: MutableList<Pair<String, String>>,
) {
    placement.header?.let { headers[it] = value }
    placement.query?.let { query += it to value }
    placement.form?.let { form += it to value }
}

/** `{@name}` in [template] replaced by its value. */
private fun fill(
    template: String,
    values: Map<String, String>,
): String =
    segments(template).joinToString("") { segment ->
        when (segment) {
            is Segment.Literal -> segment.text
            is Segment.Column -> values[segment.name] ?: throw IllegalArgumentException("Signing knows no {${segment.name}}")
        }
    }

private suspend fun hmac(
    digest: CryptographyAlgorithmId<Digest>,
    secret: ByteArray,
    message: ByteArray,
): ByteArray =
    CryptographyProvider.Default
        .get(HMAC)
        .keyDecoder(digest)
        .decodeFromByteArray(HMAC.Key.Format.RAW, secret)
        .signatureGenerator()
        .generateSignature(message)

private suspend fun hash(
    digest: CryptographyAlgorithmId<Digest>,
    bytes: ByteArray,
): ByteArray =
    CryptographyProvider.Default
        .get(digest)
        .hasher()
        .hash(bytes)

/** Coinbase provides either a raw Ed25519 key or a PEM key with an encoded algorithm identifier. */
private fun jwtAlgorithm(secret: String): JwtAlgorithm {
    val pem = normalizePem(secret)
    if ("BEGIN EC PRIVATE KEY" in pem) return JwtAlgorithm.ES256
    val block = PEM_BLOCK.find(pem) ?: return JwtAlgorithm.ED25519
    val der = Base64.decode(block.groupValues[2].filterNot { it.isWhitespace() }).toHex()
    return if ("06032b6570" in der) JwtAlgorithm.ED25519 else JwtAlgorithm.ES256
}

/** A P-256 key as a SEC1 or PKCS#8 PEM block, however its lines were pasted. */
private suspend fun p256Key(secret: String): ECDSA.PrivateKey {
    val pem = normalizePem(secret)
    val format = if ("BEGIN EC PRIVATE KEY" in pem) EC.PrivateKey.Format.PEM.SEC1 else EC.PrivateKey.Format.PEM.Generic
    return CryptographyProvider.Default
        .get(ECDSA)
        .privateKeyDecoder(EC.Curve.P256)
        .decodeFromByteArray(format, pem.encodeToByteArray())
}

/** An Ed25519 key as a PEM block, or the base64 of its 32-byte seed, alone or followed by its public key. */
private suspend fun ed25519Key(secret: String): EdDSA.PrivateKey {
    val decoder = CryptographyProvider.Default.get(EdDSA).privateKeyDecoder(EdDSA.Curve.Ed25519)
    if ("-----BEGIN" in secret) return decoder.decodeFromByteArray(EdDSA.PrivateKey.Format.PEM, normalizePem(secret).encodeToByteArray())
    val bytes = Base64.decode(secret.filterNot { it.isWhitespace() })
    return decoder.decodeFromByteArray(EdDSA.PrivateKey.Format.RAW, bytes.copyOf(ED25519_SEED_BYTES))
}

/** A PEM block with its lines put back, from a key pasted on one line or with `\n` written out. */
internal fun normalizePem(pem: String): String {
    val text = pem.replace("\\n", "\n").trim()
    val match = PEM_BLOCK.find(text) ?: return text
    val label = match.groupValues[1]
    val body = match.groupValues[2].filterNot { it.isWhitespace() }
    return buildString {
        append("-----BEGIN ").append(label).append("-----\n")
        body.chunked(PEM_LINE).forEach { append(it).append('\n') }
        append("-----END ").append(label).append("-----\n")
    }
}

/** RFC 3986's unreserved characters are sent as they are; everything else percent-encoded, the same when signing and sending. */
fun percentEncode(value: String): String =
    buildString {
        for (byte in value.encodeToByteArray()) {
            val c = byte.toInt() and BYTE
            val ch = c.toChar()
            if (ch in UNRESERVED) {
                append(ch)
            } else {
                append('%').append(UPPER_HEX[c shr NIBBLE]).append(UPPER_HEX[c and LOW_NIBBLE])
            }
        }
    }

internal fun encode(pairs: List<Pair<String, String>>): String =
    pairs.joinToString("&") { [name, value] -> percentEncode(name) + "=" + percentEncode(value) }

/** The top-level [fields] and the request's [params], as text, nested under [JsonBody.params] when it names a field. */
private fun jsonBody(
    json: JsonBody,
    params: List<Pair<String, String>>,
    fields: List<Pair<String, String>>,
): String {
    val asText = { pairs: List<Pair<String, String>> -> pairs.associate { [name, value] -> name to JsonPrimitive(value) } }
    val nested = json.params?.let { name -> mapOf(name to JsonObject(asText(params))) } ?: asText(params)
    return JsonObject(asText(fields) + nested).toString()
}

internal fun withQuery(
    url: String,
    query: List<Pair<String, String>>,
): String = if (query.isEmpty()) url else url + (if ('?' in url) "&" else "?") + encode(query)

private fun base64Url(text: String): String = URL_BASE64.encode(text.encodeToByteArray())

private fun ByteArray.toHex(): String =
    buildString {
        for (byte in this@toHex) {
            val c = byte.toInt() and BYTE
            append(LOWER_HEX[c shr NIBBLE]).append(LOWER_HEX[c and LOW_NIBBLE])
        }
    }

private val URL_BASE64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
private val PEM_BLOCK = Regex("""-----BEGIN ([A-Z ]+)-----([\s\S]*?)-----END \1-----""")
private val OK = 200..299
private val UNRESERVED = (('A'..'Z').toList() + ('a'..'z').toList() + ('0'..'9').toList() + "-._~".toList()).toSet()
private const val FORM = "application/x-www-form-urlencoded"
private const val JSON = "application/json"
private const val PEM_LINE = 64
private const val ED25519_SEED_BYTES = 32
private const val NONCE_BYTES = 16
private const val JWT_SECONDS = 120
private const val DEFAULT_TOKEN_SECONDS = 3600L
private const val TOKEN_MARGIN_SECONDS = 60L
private const val BYTE = 0xFF
private const val NIBBLE = 4
private const val LOW_NIBBLE = 0x0F
private const val LOWER_HEX = "0123456789abcdef"
private const val UPPER_HEX = "0123456789ABCDEF"
