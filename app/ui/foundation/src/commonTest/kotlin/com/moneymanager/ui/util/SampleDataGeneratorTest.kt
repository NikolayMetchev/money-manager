package com.moneymanager.ui.util

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Asset
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration

class SampleDataGeneratorTest {
    private val assets: List<Asset> =
        listOf(
            // 0-decimal fiat: the scale factor that used to make the generator throw "Rounding necessary".
            Currency(id = CurrencyId(1), code = "JPY", name = "Japanese Yen", scaleFactor = 1),
            Currency(id = CurrencyId(2), code = "USD", name = "US Dollar", scaleFactor = 100),
            Currency(id = CurrencyId(3), code = "BHD", name = "Bahraini Dinar", scaleFactor = 1000),
            CryptoAsset(id = CryptoId(1), code = "ETH", name = "Ethereum"),
        )

    @Test
    fun aSmallSampleIncludesAccountsAttributedTransfersFeesAndOrders() =
        runTest {
            val currency = assets.filterIsInstance<Currency>().first { it.code == "USD" }
            val repository =
                object : CurrencyReadRepository {
                    override fun getAllCurrencies() = flowOf(listOf(currency))

                    override fun getSystemCreatedCurrencies() = getAllCurrencies()

                    override fun getCurrencyById(id: CurrencyId) = flowOf(currency.takeIf { it.id == id })

                    override fun getCurrencyByCode(code: String) = flowOf(currency.takeIf { it.code == code })
                }
            val batches = mutableListOf<ImportBatch>()
            val engine =
                object : ImportEngine {
                    override suspend fun import(
                        batch: ImportBatch,
                        onProgress: (suspend (Progress) -> Unit)?,
                        batchSize: Int,
                    ): ImportResult {
                        batches += batch
                        return ImportResult(
                            transfersImported = batch.transfers.size,
                            createdAccountIds =
                                batch.accountsToCreate
                                    .mapIndexed { index, item -> item.key to AccountId(index + 1L) }
                                    .toMap(),
                            createdCategoryIds = batch.categories.mapIndexed { index, item -> item.key to index + 1L }.toMap(),
                            createdCryptoIds = batch.cryptoAssets.mapIndexed { index, item -> item.key to CryptoId(index + 1L) }.toMap(),
                            attributeTypeIds =
                                batch.attributeTypeNames
                                    .mapIndexed { index, name -> name to AttributeTypeId(index + 1L) }
                                    .toMap(),
                        )
                    }
                }
            val maintenance =
                object : Maintenance {
                    override suspend fun reindex() = Duration.ZERO

                    override suspend fun vacuum() = Duration.ZERO

                    override suspend fun analyze() = Duration.ZERO

                    override suspend fun refreshMaterializedViews() = Duration.ZERO

                    override suspend fun fullRefreshMaterializedViews() = Duration.ZERO
                }
            val progress = MutableStateFlow(GenerationProgress(size = SampleDataSize.SMALL, currentOperation = "Starting"))

            generateSampleData(repository, engine, maintenance, progress, SampleDataSize.SMALL, Random(42))

            val transfers = batches.single { it.transfers.isNotEmpty() }
            assertTrue(transfers.accountsToCreate.any { it.name?.lastOrNull()?.isDigit() == true })
            assertTrue(transfers.transfers.any { it.attributes.isNotEmpty() })
            assertTrue(transfers.transfers.any { it.fee != null })
            assertTrue(batches.any { it.orders.isNotEmpty() })
            assertTrue(progress.value.refreshed)

            // Exercise the public entry point with its default random source too.
            batches.clear()
            generateSampleData(repository, engine, maintenance, progress, SampleDataSize.SMALL)
            assertTrue(progress.value.refreshed)
        }

    @Test
    fun randomMoneyRoundTripsExactlyForEveryScaleFactor() {
        val random = Random(42)
        for (asset in assets) {
            repeat(500) {
                val money = randomMoney(random, asset, 0, 10_000)
                assertEquals(asset, money.asset)
                // fromDisplayValue is what threw "Rounding necessary" on a 0-decimal currency; an exact
                // round-trip proves the generated amount fits the asset's precision.
                assertEquals(money, Money.fromDisplayValue(money.toDisplayValue(), asset))
            }
        }
    }

    @Test
    fun randomMoneyOnZeroDecimalCurrencyHasNoFraction() {
        val yen = assets.first { it.code == "JPY" }
        val random = Random(7)
        repeat(200) {
            val displayValue = randomMoney(random, yen, 1, 5_000).toDisplayValue().toString()
            assertTrue('.' !in displayValue, "JPY amount $displayValue must be whole")
        }
    }

    @Test
    fun randomMoneyIsAlwaysPositive() {
        val random = Random(1)
        val zero = BigInteger(0)
        for (asset in assets) {
            repeat(200) {
                val minMajor = if (asset.scaleFactor > 1) 0L else 1L
                val money = randomMoney(random, asset, minMajor, 3)
                assertTrue(money.amount > zero, "${asset.code} amount ${money.amount} must be > 0")
            }
        }
    }
}
