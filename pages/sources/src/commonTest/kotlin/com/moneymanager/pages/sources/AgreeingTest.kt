package com.moneymanager.pages.sources

import com.moneymanager.core.db.saveImportStrategy
import com.moneymanager.core.strategy.Connections
import com.moneymanager.core.strategy.HttpReply
import com.moneymanager.core.strategy.HttpTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun bank(url: String) =
    """
    {"name":"Bank","api":{"url":"$url","auth":{"token":{"secret":"token"}}},"requests":[{"name":"payments","path":"/payments",
      "items":"payments","rules":[{"then":{
        "time":{"read":"{date}","formats":["yyyy-MM-dd"]},
        "description":"{id}",
        "lines":{"own":{"is":"own","account":{"name":"Bank account"},"asset":{"currency":"GBP"},"amount":"{amount}"},
                 "other":{"is":"claimed","account":{"name":"Cafe"}}}
      }}]}]}
    """.trimIndent()

private const val PAYMENTS = """{"payments":[{"id":"p1","date":"2026-05-02","amount":"-7"}]}"""

class AgreeingTest {
    private val asked = mutableListOf<String>()

    private val server =
        HttpTransport { request ->
            asked += request.url
            HttpReply(200, PAYMENTS)
        }

    @Test
    fun `a connection that would ask another server is sent nothing until the person agrees`() =
        sources(server) {
            ledger.database.saveImportStrategy("Bank", bank("https://bank.example"))
            val connections = Connections(ledger.database, vault)
            connections.saveSecrets(connections.register("Alice", "Bank"), mapOf("token" to "secret"))
            ledger.database.saveImportStrategy("Bank", bank("https://elsewhere.example"))

            val held = report { runs.download() }

            assertTrue(asked.isEmpty(), asked.toString())
            assertTrue(held.needs, held.toString())
            val question = held.questions.single()
            assertEquals("Alice asks another server", question.title)
            assertTrue("https://elsewhere.example" in question.about, question.about)
            val agree = question.answers.single()
            assertEquals("Send its secrets to https://elsewhere.example", agree.label)
            assertTrue(held.sections.none { it.key == "left out" }, held.toString())

            val view = report { agree.run() }

            assertEquals(1, asked.size)
            assertTrue(view.questions.isEmpty(), view.toString())
            assertTrue(view.sections.any { it.title == "1 payment is added" }, view.toString())
            assertEquals(emptySet(), connections.serversToAgree(connections.list().single()))
        }
}
