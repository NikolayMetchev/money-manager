package com.moneymanager.core.strategy

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ItemRowTest {
    @Test
    fun `a matched list checks every field on the same item and can compare numeric values within a tolerance`() {
        fun item(text: String) = Item(Json.parseToJsonElement(text))
        val current = item("""{"asset":"USD","amount":"1.0000","date":2000}""")
        val earlier =
            listOf(
                item("""{"asset":"USD","value":"1.0","time":2040,"id":"near"}"""),
                item("""{"asset":"USD","value":"2.0","time":2040,"id":"different amount"}"""),
                item("""{"asset":"GBP","value":"1.0","time":2040,"id":"different asset"}"""),
                item("""{"asset":"USD","value":"1.0","time":2101,"id":"too far"}"""),
            )
        val row = ItemRow(current, lists = mapOf("earlier" to earlier))
        val matched = row.read("@earlier[asset=asset,value~0=amount,time~100=date].id")
        assertEquals(listOf("near"), matched.map { it.value })
        assertEquals(emptyList(), row.read("@earlier[asset=asset,value~0=amount,time~10=date].id"))
    }
}
