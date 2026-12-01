package com.moneymanager.database.repository

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.importengineapi.BreakdownItemInput
import com.moneymanager.importengineapi.setBreakdown
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.createAccount
import com.moneymanager.test.database.upsertCurrencyByCode
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

class HandBreakdownTest : DbTest() {
    private class Fixture(
        val bank: AccountId,
        val shop: AccountId,
        val currency: Currency,
        val whole: Transfer,
    )

    private suspend fun fixture(): Fixture {
        val now = Clock.System.now()
        val bank = repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Bank", openingDate = now))
        val shop = repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Grocer", openingDate = now))
        val currencyId = repositories.currencyRepository.upsertCurrencyByCode("GBP", "Pound")
        val currency = repositories.currencyRepository.getCurrencyById(currencyId).first()!!
        val draft =
            Transfer(
                id = TransferId(0L),
                timestamp = now,
                description = "Groceries",
                sourceAccountId = bank,
                targetAccountId = shop,
                amount = Money.fromDisplayValue("50.00", currency),
            )
        val id =
            repositories.transactionRepository
                .createTransfers(transfers = listOf(draft), newAttributes = emptyMap(), sources = listOf(Source.SampleGenerator))
                .single()
        return Fixture(bank, shop, currency, draft.copy(id = id))
    }

    private fun Fixture.item(
        description: String,
        amount: String,
    ) = BreakdownItemInput(description, Money.fromDisplayValue(amount, currency))

    private suspend fun itemsOf(whole: TransferId): List<Transfer> {
        val ids =
            repositories.relationshipRepository
                .getByTransaction(whole)
                .first()
                .filter { it.relationshipType.id.id == WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_ID && it.related == whole }
                .flatMap { link -> link.members.filter { it.role == RelationshipRole.PRIMARY }.map { it.transactionId } }
                .filterIsInstance<TransferId>()
        return repositories.transactionRepository
            .getTransactionsByIds(ids)
            .values
            .sortedBy { it.id.id }
    }

    private suspend fun bankBalance(bank: AccountId): String {
        repositories.maintenanceService.refreshMaterializedViews()
        return repositories.transactionRepository
            .getAccountBalances()
            .first()
            .first { it.accountId == bank }
            .balance
            .toDisplayValue()
            .toString()
    }

    @Test
    fun `items are linked to the whole and excluded so only the whole counts`() =
        runDbTest {
            val f = fixture()

            val ids = repositories.importEngine.setBreakdown(f.whole, listOf(f.item("Bread", "30.00"), f.item("Milk", "20.00")))

            val items = itemsOf(f.whole.id)
            assertEquals(ids, items.map { it.id })
            assertEquals(listOf("Bread", "Milk"), items.map { it.description })
            items.forEach { item ->
                assertEquals(f.bank, item.sourceAccountId)
                assertEquals(f.shop, item.targetAccountId)
                assertEquals(f.whole.timestamp.toEpochMilliseconds(), item.timestamp.toEpochMilliseconds())
                assertTrue(
                    item.attributes.any {
                        it.attributeType.id.id == WellKnownIds.EXCLUDED_ATTR_TYPE_ID && it.value == WellKnownIds.BREAKDOWN_EXCLUSION_REASON
                    },
                )
            }
            assertEquals("-50", bankBalance(f.bank))
        }

    @Test
    fun `a single item for the whole amount stays its own transaction`() =
        runDbTest {
            val f = fixture()

            repositories.importEngine.setBreakdown(f.whole, listOf(f.item("Everything", "50.00")))

            assertEquals(listOf("Everything"), itemsOf(f.whole.id).map { it.description })
            assertEquals(
                "Groceries",
                repositories.transactionRepository
                    .getTransactionById(f.whole.id.id)
                    .first()
                    ?.description,
            )
            assertEquals("-50", bankBalance(f.bank))
        }

    @Test
    fun `an edit replaces the items and removing the breakdown deletes them`() =
        runDbTest {
            val f = fixture()
            val first = repositories.importEngine.setBreakdown(f.whole, listOf(f.item("Bread", "30.00"), f.item("Milk", "20.00")))

            val second = repositories.importEngine.setBreakdown(f.whole, listOf(f.item("Cheese", "50.00")), replacing = first)
            assertEquals(listOf("Cheese"), itemsOf(f.whole.id).map { it.description })
            assertTrue(repositories.transactionRepository.getTransactionsByIds(first).isEmpty(), "the replaced items are gone")

            repositories.importEngine.setBreakdown(f.whole, emptyList(), replacing = second)
            assertTrue(itemsOf(f.whole.id).isEmpty())
            assertTrue(repositories.transactionRepository.getTransactionsByIds(second).isEmpty())
            assertEquals("-50", bankBalance(f.bank))
        }
}
