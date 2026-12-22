package com.moneymanager.screens.cli

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueryCommandsTest {
    @Test
    fun accountsGolden() = withFixture { assertEquals(ACCOUNTS_GOLDEN, json("accounts")) }

    @Test
    fun amountsAreExactDecimalStringsWithoutTrailingZeros() =
        withFixture(seed = ::seedExtremeAmounts) {
            val amounts = mm("balances", "--account", "Wallet").data<List<AccountBalanceJson>>().map { it.asset to it.amount }

            assertEquals(listOf("BTC" to "123456789012.123456789", "ETH" to "0.000000000000000001", "GBP" to "12.5"), amounts)
        }

    @Test
    fun balancesGolden() = withFixture { assertEquals(BALANCES_GOLDEN, json("balances", "--account", "Wallet")) }

    @Test
    fun peopleGolden() = withFixture { assertEquals(PEOPLE_GOLDEN, json("people")) }

    @Test
    fun transactionsGolden() =
        withFixture {
            // "Current" is an exact name, so it wins over "Current Saver", which it is also part of.
            assertEquals(TRANSACTIONS_GOLDEN, json("transactions", "--account", "Current", "--limit", "2"))
        }

    @Test
    fun importDirsGolden() = withFixture { assertEquals(IMPORT_DIRS_GOLDEN, json("import-dirs")) }

    @Test
    fun accountsFilterByOwnerAndShowComparisonAccountsOnRequest() =
        withFixture {
            assertEquals(listOf("Wallet"), mm("accounts", "--owner", "bob").data<List<AccountJson>>().map { it.name })
            val current = mm("accounts", "--account", "^cur").data<List<AccountJson>>()
            assertEquals(listOf("Current", "Current Saver"), current.map { it.name })

            val all = mm("accounts", "--include-comparison").data<List<AccountJson>>()
            assertEquals(listOf("Koinly Wallet" to "Koinly"), all.filter { it.comparison != null }.map { it.name to it.comparison })
        }

    @Test
    fun balancesFlattenPerAssetAndFilter() =
        withFixture {
            val alice =
                mm("people")
                    .data<List<PersonJson>>()
                    .single { it.name == "Alice Smith" }
                    .id
                    .toString()
            val pounds = mm("balances", "--asset", "gbp", "--non-zero", "--owner", alice).data<List<AccountBalanceJson>>()
            assertEquals(listOf("Current" to "874.5", "Wallet" to "100"), pounds.map { it.account to it.amount })

            val btc = mm("balances", "--asset", "BTC").data<List<AccountBalanceJson>>()
            assertEquals(listOf("Employer" to "-0.00012345", "Wallet" to "0.00012345"), btc.map { it.account to it.amount })
        }

    @Test
    fun ambiguousOrUnknownNamesAreUsageErrorsListingTheCandidates() =
        withFixture {
            val owner = mm("accounts", "--owner", "Sam Lee")
            assertEquals(ExitCodes.USAGE, owner.exitCode)
            assertContains(owner.stderr, Regex("""Several people are named 'Sam Lee': Sam Lee \(id \d+\), Sam Lee \(id \d+\)"""))

            val account = mm("transactions", "--account", "Cur")
            assertEquals(ExitCodes.USAGE, account.exitCode)
            assertContains(account.stderr, Regex("""Several accounts match 'Cur': Current \(id \d+\), Current Saver"""))

            listOf(
                listOf("transactions", "--account", "Koinly"),
                listOf("transactions", "--account", "["),
                listOf("transactions", "--cursor", "bogus"),
                listOf("transactions", "--from", "March"),
                listOf("transactions", "--to", "2024-03-01T10:00:00Z"),
                listOf("transactions", "--asset", "XYZ"),
                listOf("transaction", "999"),
            ).forEach { assertEquals(ExitCodes.USAGE, mm(*it.toTypedArray()).exitCode, it.toString()) }
        }

    @Test
    fun transactionsPageThroughTheCursorAndHonourTheDateRange() =
        withFixture {
            val seen = mutableListOf<String>()
            var cursor: String? = null
            do {
                val argv = listOf("transactions", "--account", "Current", "--limit", "2") + cursor?.let { listOf("--cursor", it) }.orEmpty()
                val page = Json.decodeFromString<Envelope<List<TransactionJson>>>(json(*argv.toTypedArray()))
                seen += page.data.map { it.description }
                cursor = page.nextCursor
            } while (cursor != null)
            assertEquals(listOf("Unsave", "Save", "Milk", "To wallet", "Salary"), seen)

            // Both dates are included, and nothing older than --from is offered next.
            val ranged = json("transactions", "--account", "Current", "--from", "2024-03-01", "--to", "2024-03-02")
            val page = Json.decodeFromString<Envelope<List<TransactionJson>>>(ranged)
            assertEquals(listOf("Milk", "To wallet"), page.data.map { it.description })
            assertNull(page.nextCursor)

            val cut =
                Json.decodeFromString<Envelope<List<TransactionJson>>>(
                    json("transactions", "--account", "Current", "--from", "2024-03-02", "--limit", "3"),
                )
            assertEquals(listOf("Unsave", "Save", "Milk"), cut.data.map { it.description })
            assertNull(cut.nextCursor)
        }

    @Test
    fun transactionsOfAllAccountsCanBeFilteredByAsset() =
        withFixture {
            val bought = mm("transactions", "--asset", "btc").data<List<TransactionJson>>()

            assertEquals(listOf("Buy BTC"), bought.map { it.description })
            assertEquals(6, mm("transactions").data<List<TransactionJson>>().size)
            assertTrue(bought.single().legs.all { it.balanceAfter == null })
        }

    @Test
    fun strategiesListFileThenApiByName() =
        withFixture(installStrategies = true) {
            val all = mm("strategies").data<List<StrategyJson>>()
            val files = all.takeWhile { it.kind == "file" }
            val apis = all.drop(files.size)

            assertTrue(files.isNotEmpty() && apis.isNotEmpty())
            assertTrue(apis.all { it.kind == "api" })
            assertEquals(files.sortedBy { it.name.lowercase() }, files)
            assertEquals(apis.sortedBy { it.name.lowercase() }, apis)
            assertEquals(apis, mm("strategies", "--kind", "api").data<List<StrategyJson>>())
        }

    @Test
    fun tablesForPeople() =
        withFixture {
            val balances = mm("balances", "--non-zero", interactive = true)
            assertEquals(ExitCodes.OK, balances.exitCode, balances.stderr)
            assertContains(balances.stdout, Regex("│ Current +│ GBP +│ +874.5 │"))

            val page = mm("transactions", "--account", "Current", "--limit", "1", interactive = true)
            assertContains(page.stdout, "Unsave")
            assertContains(page.stderr, "More: rerun with --cursor ")

            listOf("accounts", "people", "import-dirs", "strategies").forEach {
                assertEquals(ExitCodes.OK, mm(it, interactive = true).exitCode, it)
            }
        }
}
