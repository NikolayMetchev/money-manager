package com.moneymanager.database.importer

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.upsertCurrencyByCode
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

// Test names in this package are dexed for the Android device test run: no commas or apostrophes.

/** What a write leaves for the next match sync to look at (#1712), and that the sync takes it. */
class MatchPendingDbTest : DbTest() {
    private val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)

    @Test
    fun `a write leaves its observations pending until a sync looks at them`() =
        runDbTest {
            val id = book(0)
            val observation = observationOf(id)

            assertTrue(observation in pending())

            sync()
            assertEquals(emptySet(), pending())
            assertNotNull(repositories.matchScopeRepository.getMatchFingerprint())
        }

    private suspend fun pending(): Set<ObservationId> = repositories.matchScopeRepository.getPendingMatchIds()

    private suspend fun sync() {
        repositories.importEngine.import(ImportBatch(syncMatches = true))
    }

    private suspend fun observationOf(id: TransferId): ObservationId =
        repositories.observationRepository
            .getObservationsOfTransaction(id)
            .single()
            .id

    private suspend fun book(index: Int): TransferId {
        val gbp =
            repositories.currencyRepository.getCurrencyById(repositories.currencyRepository.upsertCurrencyByCode("GBP", "GBP")).first()!!
        return repositories.importEngine
            .import(
                ImportBatch.manualEdits(
                    transfers =
                        listOf(
                            ImportTransfer(
                                source = Source.Manual,
                                rowKey = ImportRowKey.Manual(index.toLong()),
                                fromAccount = AccountRef.Existing(account("Bank $index")),
                                toAccount = AccountRef.Existing(account("Shop $index")),
                                timestamp = now + index.minutes,
                                description = "Coffee $index",
                                amount = Money(350L + index, gbp),
                            ),
                        ),
                ),
            ).createdTransferIds
            .values
            .single()
    }

    private suspend fun account(name: String): AccountId =
        repositories.accountRepository.createAccount(Account(id = AccountId(0), name = name, openingDate = now), Source.SampleGenerator)
}
