package com.moneymanager.domain.model.rules

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * How to talk to a provider's server (docs/v2/design/import-engine/downloads.md). None of it is about money, and none of it
 * is a secret: [Auth] only names the secrets it needs, which the person keeps in the credentials file.
 */
@Serializable
data class Api(
    val url: String,
    val auth: Auth = Auth(),
    val pace: Pace = Pace(),
    /** Headers that are the same for every request. */
    val headers: Map<String, String> = emptyMap(),
    val connect: Connect? = null,
    /** Requests carry a JSON body rather than a query or a form. */
    val json: JsonBody? = null,
    /** The query parameters are sent in the form body, but kept in the request address as evidence. */
    val formParameters: Boolean = false,
)

/**
 * A JSON body. A request's query parameters go in it as text, under [params] when it names a field, rather than in its
 * address, and what signing puts in a form field goes at its top level.
 */
@Serializable
data class JsonBody(
    val params: String? = null,
)

/** For the person: where to get a key, and what to do there. */
@Serializable
data class Connect(
    val page: String? = null,
    val steps: List<String> = emptyList(),
)

/** At most one of these; none for a server that asks for no proof. */
@Serializable
data class Auth(
    val token: TokenAuth? = null,
    val exchange: ExchangeAuth? = null,
    val sign: SignAuth? = null,
    val jwt: JwtAuth? = null,
) {
    /** The secrets the person must supply, by name. */
    val secrets: List<String>
        get() =
            listOfNotNull(
                token?.secret,
                token?.challenge?.key,
                exchange?.id,
                exchange?.secret,
                sign?.key,
                sign?.secret,
                jwt?.key,
                jwt?.secret,
            ).distinct()
}

/** The person's token goes in a header: `Authorization: Bearer <token>`. */
@Serializable
data class TokenAuth(
    val secret: String = "token",
    val header: String = "Authorization",
    val prefix: String = "Bearer ",
    val challenge: Challenge? = null,
)

/**
 * For a bank that answers "sign this first": a refused request whose response carries [header] is sent again with that
 * value signed (RSA, SHA-256) by the private key [key], in [signature].
 */
@Serializable
data class Challenge(
    val key: String = "signing key",
    val header: String = "x-2fa-approval",
    val signature: String = "X-Signature",
)

/**
 * An id and a secret, sent to [url] with HTTP basic authentication and [form], are exchanged for a token that lasts a few
 * hours. [token] and [expires] read the answer; the token then goes in an `Authorization: Bearer` header.
 */
@Serializable
data class ExchangeAuth(
    val url: String,
    val id: String = "client id",
    val secret: String = "client secret",
    val form: Map<String, String> = mapOf("grant_type" to "client_credentials"),
    val token: String = "{access_token}",
    val expires: String = "{expires_in}",
)

/**
 * Each request is signed: [message] is what is signed, in order, and [signature] where the signature goes. [put] places the
 * key, a nonce or a time before signing, so the message can include them. Templates read the request: `{@key}`,
 * `{@nonce}` (milliseconds, always more than the last), `{@millis}`, `{@seconds}`, `{@method}`, `{@path}`, `{@query}`,
 * `{@body}`, `{@name}` (the request's name) and `{@params}` (its query parameters sorted by name, each name followed by its
 * value).
 */
@Serializable
data class SignAuth(
    val algorithm: SignAlgorithm,
    val key: String = "api key",
    val secret: String = "api secret",
    /** How the secret is written: text, or the base64 of its bytes. */
    val secretIs: Encoding = Encoding.TEXT,
    val message: List<SignPart>,
    val encoding: Encoding = Encoding.HEX,
    val put: List<Placed> = emptyList(),
    val signature: Placement,
    val serverTime: ServerTime? = null,
)

/** A public clock endpoint whose response supplies the instant used for request signatures. */
@Serializable
data class ServerTime(
    val path: String,
    val read: Value,
)

@Serializable
enum class SignAlgorithm {
    @SerialName("hmac-sha256")
    HMAC_SHA256,

    @SerialName("hmac-sha512")
    HMAC_SHA512,

    @SerialName("ed25519")
    ED25519,
}

@Serializable
enum class Encoding {
    @SerialName("text")
    TEXT,

    @SerialName("hex")
    HEX,

    @SerialName("base64")
    BASE64,
}

/** Text, or `{ "sha256": [...] }`: the SHA-256 of other parts, as bytes. */
@Serializable(with = SignPartSerializer::class)
sealed interface SignPart {
    data class Text(
        val template: String,
    ) : SignPart

    data class Sha256(
        val parts: List<SignPart>,
    ) : SignPart
}

/** Where a value goes: one of a header, a query parameter or a field of a form body. */
@Serializable
data class Placement(
    val header: String? = null,
    val query: String? = null,
    val form: String? = null,
)

/** A value and where it goes. */
@Serializable
data class Placed(
    val header: String? = null,
    val query: String? = null,
    val form: String? = null,
    val value: String,
) {
    val placement: Placement get() = Placement(header, query, form)
}

/**
 * Each request carries a small signed document (a JWT) in `Authorization: Bearer`. [claims] are templates as for
 * [SignAuth], plus `{@host}`; a claim that reads as a whole number is written as one.
 */
@Serializable
data class JwtAuth(
    val algorithm: JwtAlgorithm,
    val key: String = "api key",
    val secret: String = "api secret",
    val header: Map<String, String> = emptyMap(),
    val claims: Map<String, String>,
)

@Serializable
enum class JwtAlgorithm {
    @SerialName("detect")
    DETECT,

    @SerialName("es256")
    ES256,

    @SerialName("ed25519")
    ED25519,
}

/** The least time between requests, how to recognise that there were too many, and how long to wait then. */
@Serializable
data class Pace(
    /** In milliseconds. */
    val every: Long = 0,
    val tooMany: List<Int> = listOf(TOO_MANY_REQUESTS),
    /** Initial retry delay in seconds, doubled after each rate-limit response. */
    val wait: Long = DEFAULT_WAIT,
    val tries: Int = DEFAULT_TRIES,
)

private const val TOO_MANY_REQUESTS = 429
private const val DEFAULT_WAIT = 1L
private const val DEFAULT_TRIES = 7

/** One kind of request to the server. An item of its responses is a row for [rules]. */
@Serializable
data class Request(
    val name: String,
    val path: String,
    /** Paths it was once sent to, whose kept responses are its own. */
    val earlierPaths: List<String> = emptyList(),
    val method: String = "GET",
    val query: Map<String, Value> = emptyMap(),
    /** A form body. */
    val form: Map<String, Value> = emptyMap(),
    /** Once for each item of the request with this name, which is then `{@name.field}`. */
    @SerialName("for")
    val forEach: String? = null,
    /** Which of those to ask about. */
    @SerialName("if")
    val conditions: List<Condition> = emptyList(),
    /** Where the items are: `accounts`, or `result[*]` for an object's values, whose keys are then `{@key}`. */
    val items: String? = null,
    val rules: List<Rule> = emptyList(),
    val paging: Paging? = null,
    val window: Window? = null,
    /** Each holds if the request worked, for servers that report an error in a normal response. */
    val ok: List<Condition> = emptyList(),
    /**
     * Each holds if what is asked about will get nothing new, such as a pair no longer traded. It is asked once while so,
     * which brings what was added before, and then not again.
     */
    val closed: List<Condition> = emptyList(),
    /** Whether to store its responses. Not for long lists that are the same for everybody. */
    val keep: Boolean = true,
    /** Whether it is signed: not for a list the server gives everybody, which refuses what it doesn't expect. */
    val signed: Boolean = true,
    /**
     * The least time between requests to its path, in milliseconds, for a server that limits some paths more than
     * [Pace.every] allows for. Requests with one path share it.
     */
    val every: Long = 0,
)

/** How to ask for the next page. Without it, one response is everything. */
@Serializable
data class Paging(
    val kind: PagingKind,
    /** The query parameter that asks for a page. */
    val send: String,
    /** For a token, what in the response gives it; for the last item, what in that item. */
    val read: String? = null,
    /** For a token: it is a link, whose own query asks for the next page. */
    val link: Boolean = false,
    /** For a link: which of its query parameters to send, when not all of them. */
    val linkQuery: List<String> = emptyList(),
    /** For a token: it comes percent-encoded, and is decoded so that it goes back as the server wrote it. */
    val decode: Boolean = false,
    /** For an offset: count pages, from 1, rather than items. */
    val pages: Boolean = false,
    /** How many items a page has, and the query parameter that says so. */
    val size: Int? = null,
    val sizeParameter: String? = null,
    /**
     * For the last item: what to add to a numeric id, so the page starts after it. For the oldest item: what to add to a
     * numeric time, so that others at that very time aren't missed by a server that leaves out the end it is given.
     */
    val add: Long = 0,
    /** For the oldest item: [read] is its time, in one of these formats. */
    val formats: List<String> = emptyList(),
    /**
     * For the last item: a later download starts after the last item of the answers already added, not from the start. Only
     * for a list that gains items at its end alone and never changes the ones it has.
     */
    val resume: Boolean = false,
)

@Serializable
enum class PagingKind {
    @SerialName("offset")
    OFFSET,

    @SerialName("token")
    TOKEN,

    @SerialName("last")
    LAST,

    /**
     * Before the oldest item's time, for a server that answers a stretch of time at once. A short page may still have
     * older items behind it, so only an empty one ends the walk, or reaching what the last download had.
     */
    @SerialName("oldest")
    OLDEST,
}

/**
 * The two dates a request takes. [days] is the most it allows at once, [goBack] how far back it goes. [format] is `iso`,
 * `seconds`, `milliseconds` or `date`. A window whose response meets [skip] is one the server won't answer, and is
 * passed over. The next download starts [overlap] days before where this one got to. That is the end of the dates asked,
 * unless [reached] reads an item's time: then it is just after the newest item, for a server that publishes an item later
 * than the time it gives it.
 */
@Serializable
data class Window(
    val from: String,
    val to: String? = null,
    val days: Int? = null,
    val format: String = "iso",
    val goBack: Int,
    val skip: List<Condition> = emptyList(),
    val overlap: Int = DEFAULT_OVERLAP_DAYS,
    val reached: Value? = null,
)

/** How far before where the last download got to the next one starts, for what the server added or changed late. */
const val DEFAULT_OVERLAP_DAYS = 7

/** A sign part is text, or an object with `sha256`. */
internal object SignPartSerializer : KSerializer<SignPart> {
    override val descriptor: SerialDescriptor =
        SerialDescriptor("com.moneymanager.domain.model.rules.SignPart", JsonElement.serializer().descriptor)

    override fun deserialize(decoder: Decoder): SignPart {
        val json = decoder as? JsonDecoder ?: throw SerializationException("A strategy is read from JSON")
        return fromElement(json.decodeJsonElement())
    }

    private fun fromElement(element: JsonElement): SignPart {
        when (element) {
            is JsonPrimitive -> {
                if (element.isString) return SignPart.Text(element.content)
            }

            is JsonObject -> {
                if (element.keys == setOf("sha256") && element["sha256"] is JsonArray) {
                    return SignPart.Sha256((element["sha256"] as JsonArray).map { fromElement(it) })
                }
            }

            else -> {}
        }
        throw SerializationException("A part of what is signed is text, or has sha256: $element")
    }

    override fun serialize(
        encoder: Encoder,
        value: SignPart,
    ) {
        val json = encoder as? JsonEncoder ?: throw SerializationException("A strategy is written as JSON")
        json.encodeJsonElement(toElement(value))
    }

    private fun toElement(part: SignPart): JsonElement =
        when (part) {
            is SignPart.Text -> JsonPrimitive(part.template)
            is SignPart.Sha256 -> JsonObject(mapOf("sha256" to JsonArray(part.parts.map { toElement(it) })))
        }
}
