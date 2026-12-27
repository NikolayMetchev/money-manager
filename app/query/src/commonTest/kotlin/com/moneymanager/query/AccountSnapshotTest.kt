package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountCriteria
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AccountRef
import com.moneymanager.domain.model.accounts.AccountSnapshot
import com.moneymanager.domain.model.accounts.AmbiguousAccountException
import com.moneymanager.domain.model.accounts.AmbiguousOwnerException
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.AssetRef
import com.moneymanager.domain.model.accounts.NameMatch
import com.moneymanager.domain.model.accounts.OwnerRef
import com.moneymanager.domain.model.accounts.PersonName
import com.moneymanager.domain.model.accounts.UnknownAccountException
import com.moneymanager.domain.model.accounts.UnknownOwnerException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private val GBP = AssetName(AssetKey.Linked(1), "GBP")
private val USD = AssetName(AssetKey.Linked(2), "USD")
private val BTC = AssetName(AssetKey.Linked(3), "BTC")
private val ALICE = PersonName(1, "Alice Smith")
private val BOB = PersonName(2, "Bob")

private fun amount(
    value: String,
    asset: AssetName,
) = Amount(asset, BigDecimal(value))

private fun entry(
    id: Long,
    name: String,
    owners: List<PersonName> = emptyList(),
    balances: List<Amount> = emptyList(),
    otherNames: List<String> = emptyList(),
) = AccountEntry(AccountName(AccountKey.Linked(id), name), owners, otherNames, balances = balances)

class AccountSnapshotTest {
    private val current = entry(1, "Monzo Current", listOf(ALICE), listOf(amount("100.5", GBP), amount("0", USD)))
    private val joint = entry(2, "Joint Savings (old)", listOf(ALICE, BOB), listOf(amount("2000", GBP)))
    private val wallet = entry(3, "Kraken Wallet", listOf(BOB), listOf(amount("0.25", BTC), amount("-3", GBP)))
    private val empty = entry(4, "Empty", otherNames = listOf("Earlier title"))
    private val theirs = AccountEntry(AccountName(AccountKey.Comparison(5), "Koinly Kraken"), comparison = "Koinly")
    private val snapshot = AccountSnapshot(listOf(current, joint, wallet, empty, theirs), listOf(ALICE, BOB))

    private fun ids(criteria: AccountCriteria) =
        snapshot.filter(criteria).map {
            when (val key = it.account.key) {
                is AccountKey.Linked -> key.id
                is AccountKey.Comparison -> key.id
                is AccountKey.Named -> 0
            }
        }

    @Test
    fun `no criteria keeps everything but comparison accounts`() {
        assertEquals(listOf(current, joint, wallet, empty), snapshot.filter(AccountCriteria()))
    }

    @Test
    fun `including comparisons keeps their accounts`() {
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), ids(AccountCriteria(includeComparison = true)))
    }

    @Test
    fun `comparison count and available assets cover every account`() {
        assertEquals(1, snapshot.comparisonAccountCount)
        assertEquals(listOf("BTC", "GBP", "USD"), snapshot.availableAssets.map { it.symbol })
    }

    @Test
    fun `text ignores case and takes pattern characters literally`() {
        assertEquals(listOf(1L, 2L), ids(AccountCriteria(name = NameMatch.Substring("O"))))
        assertEquals(listOf(2L), ids(AccountCriteria(name = NameMatch.Substring("(OLD)"))))
        assertEquals(emptyList(), ids(AccountCriteria(name = NameMatch.Substring("^Monzo"))))
    }

    @Test
    fun `an older name is found too`() {
        assertEquals(listOf(4L), ids(AccountCriteria(name = NameMatch.Substring("earlier"))))
        assertEquals(empty, snapshot.resolveAccount(AccountRef.Name(NameMatch.Substring("Earlier title"))))
    }

    @Test
    fun `a pattern matches anywhere ignoring case`() {
        assertEquals(listOf(1L), ids(AccountCriteria(name = NameMatch.Pattern("^monzo"))))
        assertEquals(listOf(1L, 3L), ids(AccountCriteria(name = NameMatch.Pattern("current|wallet"))))
        assertEquals(listOf(3L, 5L), ids(AccountCriteria(name = NameMatch.Pattern("kraken"), includeComparison = true)))
    }

    @Test
    fun `a bad pattern fails when built`() {
        assertFailsWith<IllegalArgumentException> { NameMatch.Pattern("(unclosed") }
    }

    @Test
    fun `owners by id keep the accounts of any of them`() {
        assertEquals(listOf(1L, 2L), ids(AccountCriteria(owners = setOf(OwnerRef.Id(1)))))
        assertEquals(listOf(1L, 2L, 3L), ids(AccountCriteria(owners = setOf(OwnerRef.Id(1), OwnerRef.Id(2)))))
    }

    @Test
    fun `owners by name match the full name ignoring case`() {
        assertEquals(listOf(1L, 2L), ids(AccountCriteria(owners = setOf(OwnerRef.Name("alice smith")))))
        assertEquals(listOf(2L, 3L), ids(AccountCriteria(owners = setOf(OwnerRef.Name("BOB")))))
    }

    @Test
    fun `an unknown owner name fails`() {
        val error = assertFailsWith<UnknownOwnerException> { snapshot.filter(AccountCriteria(owners = setOf(OwnerRef.Name("Carol")))) }
        assertEquals("Carol", error.name)
    }

    @Test
    fun `an ambiguous owner name lists the candidates`() {
        val other = BOB.copy(id = 3)
        val error =
            assertFailsWith<AmbiguousOwnerException> {
                snapshot.copy(people = listOf(ALICE, BOB, other)).filter(AccountCriteria(owners = setOf(OwnerRef.Name("bob"))))
            }
        assertEquals(listOf(BOB, other), error.candidates)
    }

    @Test
    fun `an asset filter keeps holders and lists only those assets`() {
        val result = snapshot.filter(AccountCriteria(assets = setOf(AssetRef.Key(BTC.key))))
        assertEquals(listOf(wallet.copy(balances = listOf(amount("0.25", BTC)))), result)
    }

    @Test
    fun `asset symbols match ignoring case`() {
        val result = snapshot.filter(AccountCriteria(assets = setOf(AssetRef.Symbol("gbp"), AssetRef.Symbol("usd"))))
        assertEquals(listOf(current, joint, wallet.copy(balances = listOf(amount("-3", GBP)))), result)
    }

    @Test
    fun `an unknown asset symbol matches nothing`() {
        assertEquals(emptyList(), ids(AccountCriteria(assets = setOf(AssetRef.Symbol("XYZ")))))
    }

    @Test
    fun `non zero only drops zero balances and accounts left without`() {
        val result = snapshot.filter(AccountCriteria(nonZeroOnly = true))
        assertEquals(listOf(current.copy(balances = listOf(amount("100.5", GBP))), joint, wallet), result)
        assertEquals(emptyList(), ids(AccountCriteria(assets = setOf(AssetRef.Symbol("USD")), nonZeroOnly = true)))
    }

    @Test
    fun `criteria combine with and`() {
        val criteria =
            AccountCriteria(
                owners = setOf(OwnerRef.Name("Bob")),
                name = NameMatch.Pattern("kraken"),
                assets = setOf(AssetRef.Symbol("BTC")),
                nonZeroOnly = true,
            )
        assertEquals(listOf(3L), ids(criteria))
        assertEquals(emptyList(), ids(criteria.copy(owners = setOf(OwnerRef.Id(1)))))
    }

    private val saver = entry(2, "Current Saver")
    private val named = AccountSnapshot(listOf(entry(1, "Current"), saver, theirs))

    private fun pattern(text: String) = AccountRef.Name(NameMatch.Pattern(text))

    @Test
    fun `a key or a pattern that matches one account finds it`() {
        assertEquals(saver, named.resolveAccount(AccountRef.Key(AccountKey.Linked(2))))
        assertEquals(saver, named.resolveAccount(pattern("saver")))
    }

    @Test
    fun `an exact name wins over the longer names it is part of`() {
        assertEquals(AccountKey.Linked(1), named.resolveAccount(pattern("current")).account.key)
    }

    @Test
    fun `several matches list the candidates`() {
        val error = assertFailsWith<AmbiguousAccountException> { named.resolveAccount(pattern("^cur")) }
        assertEquals(listOf("Current", "Current Saver"), error.candidates.map { it.name })
    }

    @Test
    fun `comparison accounts need including by name but not by key`() {
        assertFailsWith<UnknownAccountException> { named.resolveAccount(pattern("koinly")) }
        assertEquals(theirs, named.resolveAccount(pattern("koinly"), includeComparison = true))
        assertEquals(theirs, named.resolveAccount(AccountRef.Key(AccountKey.Comparison(5))))
        assertFailsWith<UnknownAccountException> { named.resolveAccount(AccountRef.Key(AccountKey.Linked(99))) }
    }

    @Test
    fun `cursors round trip and anything else is refused`() {
        val position = TransactionPosition("2026-03-05", 1_772_668_800_000, 5)
        assertEquals(position, TransactionPosition.decode(position.encode()))
        for (bad in listOf("", "abc", "1.2.3", "2026-03-05.", ".1", "yesterday.1")) {
            assertFailsWith<IllegalArgumentException>(bad) { TransactionPosition.decode(bad) }
        }
        assertFailsWith<IllegalArgumentException> { parseDate("yesterday") }
    }
}
