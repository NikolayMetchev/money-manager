package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.nextToken
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NextTokenTest {
    private fun evaluation(body: String) = Evaluation(ItemRow(Item(Json.parseToJsonElement(body))), emptyMap(), Compiled())

    private fun body(token: String) = """{ "retCode": 0, "result": { "list": [], "nextPageCursor": "$token" } }"""

    private val cursor = Paging(PagingKind.TOKEN, send = "cursor", read = "result.nextPageCursor")

    @Test
    fun `a token is sent back exactly as it came`() {
        assertEquals("abc%3A1", nextToken(cursor, evaluation(body("abc%3A1")), sent = null))
    }

    @Test
    fun `a percent-encoded token is decoded so that it goes back as the server wrote it`() {
        assertEquals("132766:2,132766:2", nextToken(cursor.copy(decode = true), evaluation(body("132766%3A2%2C132766%3A2")), sent = null))
    }

    @Test
    fun `a blank or absent or echoed token ends the pages`() {
        val decoded = cursor.copy(decode = true)

        assertNull(nextToken(decoded, evaluation(body("")), sent = null))
        assertNull(nextToken(decoded, evaluation("""{ "result": { "list": [] } }"""), sent = null))
        assertNull(nextToken(decoded, evaluation(body("1%3A2")), sent = "1:2"))
    }
}
