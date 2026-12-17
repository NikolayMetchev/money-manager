package com.moneymanager.core.engine

import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.PersonRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecognitionTest {
    @Test
    fun `a bank identity resolves an iban when the display name is ambiguous`() {
        val first = AccountRecord(listOf(Fact("Savings")), listOf(Fact(AccountIdentifier.BankAccount("GB", "20-00-00", "12345678"))))
        val second = AccountRecord(listOf(Fact("Savings")), listOf(Fact(AccountIdentifier.BankAccount("GB", "30-00-00", "12345678"))))
        val report = AccountRecord(listOf(Fact(" savings ")), listOf(Fact(AccountIdentifier.Iban("GB00 TEST 2000 0012 3456 78"))))
        assertEquals(first, recogniseAccount(report, listOf(second, first)))
        assertNull(recogniseAccount(report.copy(identifiers = emptyList()), listOf(first, second)))
    }

    @Test
    fun `names compare without case and repeated whitespace`() {
        val stored = PersonRecord(listOf(Fact("Jo Bloggs")))
        assertEquals(stored, recognisePerson(PersonRecord(listOf(Fact(" jo   BLOGGS "))), listOf(stored)))
    }
}
