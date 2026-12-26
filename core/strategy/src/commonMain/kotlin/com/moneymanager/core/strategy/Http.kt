package com.moneymanager.core.strategy

import com.moneymanager.httpclient.platformHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent

/** One request as it goes to the server, signed. */
class HttpCall(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val contentType: String? = null,
)

/** The server's answer. Header names are in lower case. */
class HttpReply(
    val status: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
)

/** What sends requests: the platform's HTTP client, or a test's server. */
fun interface HttpTransport {
    suspend fun send(call: HttpCall): HttpReply
}

/**
 * The platform's own HTTP client. It follows no redirect: one would take the headers and body, and with them what proves
 * who asks, to whatever server the answer names.
 */
class PlatformTransport(
    private val client: HttpClient =
        platformHttpClient {
            expectSuccess = false
            followRedirects = false
        },
) : HttpTransport {
    override suspend fun send(call: HttpCall): HttpReply {
        val response =
            client.request(call.url) {
                method = HttpMethod.parse(call.method.uppercase())
                call.headers.forEach { [name, value] -> header(name, value) }
                call.body?.let { body ->
                    setBody(TextContent(body, call.contentType?.let { ContentType.parse(it) } ?: ContentType.Text.Plain))
                }
            }
        return HttpReply(
            response.status.value,
            response.bodyAsText(),
            response.headers.names().associate { it.lowercase() to response.headers[it].orEmpty() },
        )
    }
}
