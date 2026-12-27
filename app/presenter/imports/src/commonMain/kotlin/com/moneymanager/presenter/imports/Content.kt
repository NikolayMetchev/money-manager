package com.moneymanager.presenter.imports

import com.moneymanager.presenter.parts.dateText
import com.moneymanager.query.SourceRequest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** A way to look at what a source holds. */
enum class ContentView(
    val title: String,
) {
    ROWS("Rows"),
    ITEMS("Items"),
    REQUESTS("Requests"),
    PAGES("Pages"),
    TABLES("Tables"),
}

/** The rows of a table of a database file, as the file holds them. */
data class TableContent(
    val tables: List<String>,
    val table: String,
    /** Each row as its values with the names of their columns. */
    val rows: List<List<Pair<String, String>>>,
    /** Whether the table has more rows than these. */
    val more: Boolean,
)

/** One request of a download with everything that was kept of it. */
data class RequestLine(
    val title: String,
    /** When it was asked and how long the answer took. */
    val about: String,
    val headers: List<String>,
    /** The answer, laid out, a line at a time. */
    val answer: List<String>,
)

private val LAID_OUT = Json { prettyPrint = true }

/** Longer lines are cut into several, so that no part of an answer is too large to draw. */
private const val LINE_LENGTH = 200

fun requestLine(request: SourceRequest): RequestLine {
    val asked = request.requestedAt.toLocalDateTime(TimeZone.UTC)
    val took = request.respondedAt?.let { "answered after ${(it - request.requestedAt).inWholeMilliseconds} ms" }
    val response = request.response
    return RequestLine(
        "${request.method} ${request.url}",
        listOf("${dateText(asked.date)} ${asked.time} UTC", took ?: "not answered").joinToString("  ·  "),
        request.headers.map { [name, value] -> "$name: $value" },
        response?.let(::laidOut).orEmpty(),
    )
}

/** JSON over several lines; what isn't JSON as it came. */
private fun laidOut(answer: String): List<String> =
    runCatching {
        // A bare word would be read as a text and come back in quotes.
        require(answer.trimStart().firstOrNull() in setOf('{', '['))
        LAID_OUT.encodeToString(JsonElement.serializer(), LAID_OUT.parseToJsonElement(answer))
    }.getOrDefault(answer)
        .lines()
        .flatMap { line -> line.chunked(LINE_LENGTH).ifEmpty { listOf("") } }
