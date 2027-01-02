package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.OrderMeasure
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.OrderQuantity
import com.moneymanager.domain.model.OrderRecord
import com.moneymanager.domain.model.OrderSide
import com.moneymanager.domain.model.OrderState
import com.moneymanager.domain.model.accounts.AccountKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class OrdersQueriesTest {
    private val number = OrderNumber("Exchange order", "8841")

    private fun order(
        state: OrderState,
        quantity: String,
    ) = OrderRecord(
        number,
        AccountRecord(listOf(Fact("Exchange")), emptyList()),
        Instant.parse("2026-05-03T09:00:00Z"),
        OrderSide.BUY,
        asset("ETH"),
        asset("GBP"),
        state,
        OrderQuantity(OrderMeasure.ASSET, BigDecimal(quantity)),
        BigDecimal("2000"),
    )

    private fun fill(
        second: Int,
        gbp: String,
        eth: String,
    ) = ImportRecord(
        EventTime.Exact(Instant.parse("2026-05-03T10:00:0${second}Z")),
        "Bought ETH",
        lines =
            listOf(
                own("Exchange", gbp).copy(exchanged = true),
                own("Exchange", eth, "ETH").copy(exchanged = true),
            ),
        fillOf = number,
    )

    @Test
    fun `an order is what its newest record says and lists its fills`() =
        engineLedger { database ->
            database.import(statement("open", emptyList(), orders = listOf(order(OrderState.OPEN, "3"))))
            database.import(
                statement(
                    "filled",
                    listOf(fill(1, "-2000", "1"), fill(2, "-4000", "2")),
                    producedAt = NOW + 1.days,
                    orders = listOf(order(OrderState.FILLED, "2.5")),
                ),
            )
            val account =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .single()
                    .account.key
            val id = (account as AccountKey.Linked).id
            val queries = OrderQueries(database)
            val shown = queries.orders(id).single()
            assertEquals("8841" to "Exchange order", shown.number to shown.type)
            val terms = assertNotNull(shown.terms)
            assertEquals("FILLED" to "BUY", terms.state to terms.side)
            assertEquals("ETH" to "GBP", terms.asset to terms.against)
            assertEquals("2.5" to "2000", terms.quantity.toString() to terms.limitPrice.toString())
            assertEquals("3" to "6000", shown.filled.asset.toString() to shown.filled.against.toString())
            assertEquals(2, shown.transactions.size)
            assertEquals(1, queries.count(id))
            assertEquals(listOf(shown), queries.orders(id, states = setOf("FILLED")))
            assertEquals(emptyList(), queries.orders(id, states = setOf("OPEN")))
            val detail = assertNotNull(queries.order(shown.id))
            assertEquals("Exchange", detail.account?.name)
            assertEquals(2, detail.trades.size)
            assertEquals(listOf("filled.csv", "open.csv"), detail.states.map { it.sourceName })
        }

    @Test
    fun `a newer record without a limit leaves the one another source gave`() =
        engineLedger { database ->
            database.import(statement("api", emptyList(), orders = listOf(order(OrderState.OPEN, "3"))))
            val export = order(OrderState.CANCELLED, "3").copy(limit = null)
            database.import(statement("export", emptyList(), producedAt = NOW + 1.days, orders = listOf(export)))
            val account =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .single()
                    .account.key
            val queries = OrderQueries(database)
            val shown = queries.orders((account as AccountKey.Linked).id).single()
            assertEquals("CANCELLED" to "2000", shown.terms?.state to shown.terms?.limitPrice.toString())
            val detail = assertNotNull(queries.order(shown.id))
            assertEquals(shown.terms, detail.order.terms)
            assertEquals(listOf(null, "2000"), detail.states.map { it.terms.limitPrice?.toString() }, "each source says only its own")
        }
}
