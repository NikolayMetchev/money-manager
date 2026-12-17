package com.moneymanager.core.model

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class ImportBatchTest {
    @Test
    fun `the two reports keep separate dates rows and inputs for the same transfer`() {
        val time = Instant.parse("2026-12-01T09:00:00Z")
        val monzo = AccountRecord(listOf(Fact("Account 40005678")), emptyList())
        val marcus = AccountRecord(listOf(Fact("Marcus")), emptyList())
        val gbp = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))), kind = Fact(AssetKind.CURRENCY))
        val row = SourceRow(0, 1)
        val debit =
            ImportLine(Standing.Own, LineAccount.Reported(monzo), gbp, BigDecimal("-25.00"), setOf(row), listOf(Place.Cell(0, 1, 7)))
        val credit =
            ImportLine(Standing.Own, LineAccount.Reported(marcus), gbp, BigDecimal("25.00"), setOf(row), listOf(Place.Cell(0, 1, 2)))
        val claim = debit.copy(standing = Standing.Claimed, account = credit.account, amount = -debit.amount)
        val sent = ImportRecord(EventTime.Exact(time), "To Marcus", lines = listOf(debit, claim))
        val received = ImportRecord(EventTime.DateOnly(LocalDate(2026, 12, 1)), "From Monzo", lines = listOf(credit))
        val batch = ImportBatch(SourceKey("monzo"), producedAt = time, reading = Reading("Monzo CSV", monzo), records = listOf(sent))
        val leg = Leg(marcus, gbp, credit.amount)
        assertEquals(
            debit.places,
            batch.records
                .single()
                .lines
                .last()
                .places,
        )
        assertFalse(credit.places == claim.places)
        assertEquals(credit.rows, claim.rows)
        assertFalse(sent.time == received.time)
        assertEquals(0, leg.amount.compareTo(claim.amount))
    }

    @Test
    fun `a fee and its account facts can use JSON evidence in the same coordinate type`() {
        val place = Place.JsonPath(0, "$.transfers[0].fee")
        val owner = PersonRecord(listOf(Fact("Holder", listOf(place))))
        val account = AccountRecord(emptyList(), emptyList(), owners = listOf(Fact(owner, listOf(place))))
        val asset = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
        val fee = ImportLine(Standing.Own, LineAccount.FeeOf(0), asset, BigDecimal("-1"), emptySet(), listOf(place))
        val declined = Outcome.Declined("Insufficient funds")
        val record = ImportRecord(EventTime.Exact(Instant.DISTANT_PAST), "Payment", outcome = declined, lines = listOf(fee))
        assertEquals(account.owners.single().places, fee.places)
        assertEquals(declined, record.outcome)
        assertTrue(fee.rows.isEmpty())
    }

    @Test
    fun `identifiers keep their namespace when providers reuse the same value`() {
        val accountIds =
            listOf<AccountIdentifier>(
                AccountIdentifier.BankAccount("GB", "010203", "40005678"),
                AccountIdentifier.Iban("GB00TEST01020340005678"),
                AccountIdentifier.CardLastFour("5678"),
                AccountIdentifier.Other("provider", "40005678"),
            )
        val assets =
            mapOf(
                AssetKind.CURRENCY to AssetIdentifier.CurrencyCode("GBP"),
                AssetKind.CRYPTO to AssetIdentifier.ProviderCode("exchange", "GBP"),
                AssetKind.SECURITY to AssetIdentifier.Ticker("GBP"),
                AssetKind.PROPERTY to AssetIdentifier.Other("holding", "GBP"),
            )
        val account = AccountRecord(emptyList(), accountIds.map { Fact(it) })
        assertEquals(accountIds.toSet(), account.identifiers.map { it.value }.toSet())
        assertEquals(4, assets.values.toSet().size)
    }
}
