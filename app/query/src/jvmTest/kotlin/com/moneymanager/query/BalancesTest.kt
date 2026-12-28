package com.moneymanager.query

import com.moneymanager.database.repository.repositories
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.database.writer.write
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Nothing is worked out ahead: balances are added up from the legs each time. So whatever is done to the ledger, the two
 * ways of reading them have to give the same.
 */
class BalancesTest {
    private class World(
        val fixture: LedgerFixture,
        val bank: Account,
        val shop: Account,
        val pound: Asset,
    ) {
        private val accounts = fixture.database.repositories.accounts
        private val transactions = TransactionQueries(fixture.database)

        suspend fun pay(
            date: String,
            amount: String,
            from: Account = bank,
            to: Account = shop,
            asset: Asset = pound,
        ) = fixture.transaction(date, Entry(from, asset, "-$amount"), Entry(to, asset, amount))

        suspend fun balance(
            account: Account,
            asset: Asset = pound,
        ): String? =
            accounts
                .snapshot()
                .accounts
                .firstOrNull { it.account.key == account.key }
                ?.balances
                ?.firstOrNull { it.asset.key == asset.key }
                ?.value
                ?.toString()

        /** The balance after each row of the account, newest first. */
        suspend fun running(account: Account): List<String> =
            transactions.page(TransactionFilter(account.key), 100).rows.map {
                it.legs
                    .first()
                    .balanceAfter
                    .toString()
            }

        suspend fun move(
            transaction: Long,
            date: String,
        ) = fixture.move(transaction, date)

        suspend fun delete(transaction: Long) =
            fixture.database.write.ledgerQueries
                .deleteTransaction(transaction)
    }

    private fun world(block: suspend World.() -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                val fixture = LedgerFixture(database)
                val world = World(fixture, fixture.account("Bank"), fixture.account("Shop"), fixture.asset("GBP"))
                world.pay("2026-03-10", "1")
                world.pay("2026-03-20", "2")
                world.block()
            }
        }

    @Test
    fun `a payment after all others`() =
        world {
            pay("2026-03-30", "4")
            assertEquals(listOf("-7", "-3", "-1"), running(bank))
            assertEquals("-7", balance(bank))
        }

    @Test
    fun `a payment between others`() =
        world {
            pay("2026-03-15", "4")
            assertEquals(listOf("-7", "-5", "-1"), running(bank))
            assertEquals("-7", balance(bank))
        }

    @Test
    fun `a payment before all others`() =
        world {
            pay("2026-03-01", "4")
            assertEquals(listOf("-7", "-5", "-4"), running(bank))
            assertEquals("-7", balance(bank))
        }

    @Test
    fun `a payment moved after all others`() =
        world {
            val moved = pay("2026-03-01", "4")
            move(moved, "2026-03-30")
            assertEquals(listOf("-7", "-3", "-1"), running(bank))
        }

    @Test
    fun `a payment whose accounts change`() =
        world {
            val changed = pay("2026-03-30", "4")
            val savings = fixture.account("Savings")
            val cafe = fixture.account("Cafe")
            fixture.database.write.ledgerQueries
                .deleteTransactionLegs(changed)
            fixture.leg(changed, Entry(savings, pound, "-4"), "2026-03-30")
            fixture.leg(changed, Entry(cafe, pound, "4"), "2026-03-30")
            assertEquals(listOf("-3", "3", "-4", "4"), listOf(bank, shop, savings, cafe).map { balance(it) })
            assertEquals(listOf("-3", "-1"), running(bank))
        }

    @Test
    fun `a deleted payment`() =
        world {
            delete(pay("2026-03-15", "4"))
            assertEquals(listOf("-3", "-1"), running(bank))
            assertEquals("-3", balance(bank))
        }

    @Test
    fun `an account with every payment deleted holds nothing`() =
        world {
            val savings = fixture.account("Savings")
            delete(pay("2026-03-15", "4", from = savings))
            assertEquals(null, balance(savings))
            assertEquals(emptyList(), running(savings))
        }

    @Test
    fun `a new account`() =
        world {
            val savings = fixture.account("Savings")
            pay("2026-03-15", "4", to = savings)
            assertEquals("4", balance(savings))
            assertEquals(listOf("4"), running(savings))
        }

    @Test
    fun `a new asset`() =
        world {
            val dollar = fixture.asset("USD")
            pay("2026-03-15", "4", asset = dollar)
            assertEquals("-4", balance(bank, dollar))
            assertEquals("-3", balance(bank))
            assertEquals(listOf("-3", "-4", "-1"), running(bank))
        }

    @Test
    fun `several changes at once`() =
        world {
            val first = pay("2026-03-01", "4")
            pay("2026-03-25", "8")
            delete(first)
            pay("2026-03-11", "16")
            assertEquals(listOf("-27", "-19", "-17", "-1"), running(bank))
            assertEquals("-27", balance(bank))
        }

    @Test
    fun `the newest running balance is the account balance`() =
        world {
            val changed = pay("2026-03-15", "0.000000000000000001")
            move(changed, "2026-03-01")
            pay("2026-03-31", "123456789012345.5")
            for (account in listOf(bank, shop)) assertEquals(balance(account), running(account).first())
        }

    @Test
    fun `a payment that did not happen is listed and not counted`() =
        world {
            val declined = pay("2026-03-15", "4")
            fixture.database.write.ledgerQueries
                .voidTransaction(declined, "Declined")
            assertEquals("-3", balance(bank))
            assertEquals(listOf("-3", "-1", "-1"), running(bank))
        }
}
