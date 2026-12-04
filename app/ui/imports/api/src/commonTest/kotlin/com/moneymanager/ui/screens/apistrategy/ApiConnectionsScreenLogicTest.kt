package com.moneymanager.ui.screens.apistrategy

import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.apistrategy.ApiAccountMappings
import com.moneymanager.domain.model.apistrategy.ApiAccountsSource
import com.moneymanager.domain.model.apistrategy.ApiDataEndpoint
import com.moneymanager.domain.model.apistrategy.ApiEndpointConfig
import com.moneymanager.domain.model.apistrategy.ApiEndpointKind
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.model.apistrategy.ApiStrategyConfig
import com.moneymanager.domain.model.apistrategy.ApiTransactionMappings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * The connect-and-advance rule: after connecting (or skipping) one API, the checklist opens the next one
 * still worth setting up.
 */
class ApiConnectionsScreenLogicTest {
    private val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)

    private fun strategy(name: String): ApiImportStrategy =
        ApiImportStrategy(
            id = ApiImportStrategyId(Uuid.random()),
            name = name,
            config =
                ApiStrategyConfig(
                    baseUrl = "https://api.$name.com",
                    accounts =
                        ApiAccountsSource.Downloaded(
                            endpoint = ApiEndpointConfig(path = "/accounts", responseArrayKey = "accounts"),
                            mappings = ApiAccountMappings(),
                        ),
                    dataEndpoints =
                        listOf(
                            ApiDataEndpoint(
                                endpoint = ApiEndpointConfig(path = "/transactions", responseArrayKey = "transactions"),
                                kind = ApiEndpointKind.BANK_TRANSACTIONS,
                                transactionMappings = ApiTransactionMappings(),
                            ),
                        ),
                ),
            createdAt = now,
            updatedAt = now,
        )

    private val monzo = strategy("monzo")
    private val starling = strategy("starling")
    private val wise = strategy("wise")
    private val all = listOf(monzo, starling, wise)

    @Test
    fun masksShortTokensCompletelyAndKeepsOnlyTheEdgesOfLongOnes() {
        assertEquals("••••", maskToken("12345678"))
        assertEquals("abcd…wxyz", maskToken("abcd123wxyz"))
    }

    @Test
    fun picksTheNextStrategyAfterTheOneJustConnected() {
        assertEquals(
            starling,
            nextApiToSetUp(all, connectedStrategyIds = setOf(monzo.id), skippedStrategyIds = emptySet(), after = monzo.id),
        )
    }

    @Test
    fun passesOverStrategiesThatAreAlreadyConnected() {
        assertEquals(
            wise,
            nextApiToSetUp(
                all,
                connectedStrategyIds = setOf(monzo.id, starling.id),
                skippedStrategyIds = emptySet(),
                after = monzo.id,
            ),
        )
    }

    @Test
    fun passesOverStrategiesSkippedThisVisit() {
        assertEquals(
            wise,
            nextApiToSetUp(
                all,
                connectedStrategyIds = setOf(monzo.id),
                skippedStrategyIds = setOf(starling.id),
                after = monzo.id,
            ),
        )
    }

    @Test
    fun wrapsAroundToAnEarlierStrategyStillNeedingSetup() {
        // Connected the last one first: the only candidate left is behind it in the list.
        assertEquals(
            monzo,
            nextApiToSetUp(
                all,
                connectedStrategyIds = setOf(wise.id, starling.id),
                skippedStrategyIds = emptySet(),
                after = wise.id,
            ),
        )
    }

    @Test
    fun returnsNullWhenNothingIsLeftToSetUp() {
        assertNull(
            nextApiToSetUp(
                all,
                connectedStrategyIds = setOf(monzo.id, wise.id),
                skippedStrategyIds = setOf(starling.id),
                after = monzo.id,
            ),
        )
    }

    @Test
    fun startsAtTheFirstCandidateWhenNothingHasBeenConnectedYet() {
        assertEquals(
            monzo,
            nextApiToSetUp(all, connectedStrategyIds = emptySet(), skippedStrategyIds = emptySet(), after = null),
        )
    }
}
