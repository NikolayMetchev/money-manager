package com.moneymanager.presenter.spending

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.query.BankCategory
import com.moneymanager.query.CategoryName
import com.moneymanager.query.UnexplainedGroup
import com.moneymanager.query.UnexplainedPayment
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val SHOPPING = CategoryName(1, "Shopping")
private val GIFTS = CategoryName(2, "Gifts")

class UncategorisedTest {
    private fun shopGroup(
        earlier: CategoryName?,
        bank: BankCategory?,
    ) = UnexplainedGroup(
        AccountName(AccountKey.Named("Shop"), "Shop"),
        true,
        listOf(
            UnexplainedPayment(1, 1, LocalDate(2026, 3, 1), "Shop", AssetName(AssetKey.Named("GBP"), "GBP"), BigDecimal("5")),
        ),
        earlier,
        bank,
    )

    private fun said(
        earlier: CategoryName?,
        words: String,
        category: CategoryName?,
    ): String {
        val model = Uncategorised(listOf(shopGroup(earlier, BankCategory(words, "Monzo", category))), "GBP")
        val group = model.model(wentOut = true, GroupOrder.MOST).groups.single()
        return "${group.suggestion?.name}, ${group.accordingTo}, ${group.bankSays}"
    }

    @Test
    fun `what a bank calls a payment is shown and offered where nothing earlier is`() {
        assertEquals("Shopping, Monzo, null", said(null, "Shopping", SHOPPING))
        assertEquals("null, null, Monzo says: Cash", said(null, "Cash", null))
        assertEquals("Gifts, null, Monzo says: Shopping", said(GIFTS, "Shopping", SHOPPING))
        assertEquals("Shopping, null, null", said(SHOPPING, "Shopping", SHOPPING))
        assertEquals("Gifts, null, Monzo says: Cash", said(GIFTS, "Cash", null))
    }
}
