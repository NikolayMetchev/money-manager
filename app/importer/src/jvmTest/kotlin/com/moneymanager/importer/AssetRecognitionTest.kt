package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AssetRecognitionTest {
    @Test
    fun `catalogue codes recognise a used asset without creating other catalogue assets`() =
        runTest {
            withInMemoryLedger { database ->
                val bitcoin =
                    AssetRecord(
                        names = listOf(Fact("Bitcoin")),
                        identifiers =
                            listOf(
                                Fact(AssetIdentifier.Ticker("BTC")),
                                Fact(AssetIdentifier.ProviderCode("Kraken asset code", "XBT")),
                            ),
                        kind = Fact(AssetKind.CRYPTO),
                        decimals = Fact(8),
                    )
                val other =
                    AssetRecord(
                        names = listOf(Fact("Ether")),
                        identifiers = listOf(Fact(AssetIdentifier.Ticker("ETH"))),
                    )
                assertTrue(database.applyRequest(ImportRequest(listOf(catalogue(listOf(bitcoin, other))), TIME)).changed)
                assertTrue(
                    database.read.entitiesQueries
                        .entitiesOfKind("ASSET")
                        .awaitAsList()
                        .isEmpty(),
                )
                val source =
                    withAsset(
                        "Exchange",
                        "Wallet",
                        "-1",
                        AssetRecord(identifiers = listOf(Fact(AssetIdentifier.ProviderCode("Kraken asset code", "XBT")))),
                    )
                assertTrue(database.applyRequest(ImportRequest(listOf(source), TIME)).changed)
                val asset =
                    database.read.entitiesQueries
                        .entitiesOfKind("ASSET")
                        .awaitAsOne()
                assertEquals("Bitcoin", asset.name)
                assertEquals(
                    "BTC",
                    database.read.assetsQueries
                        .assetSymbol(asset.id)
                        .awaitAsOne(),
                )
                assertEquals(
                    "CRYPTO",
                    database.read.assetsQueries
                        .kindOf(asset.id)
                        .awaitAsOne(),
                )
                assertEquals(
                    8L,
                    database.testReads.entityReadsQueries
                        .decimalsOf(asset.id)
                        .awaitAsOne(),
                )
                assertEquals(
                    setOf("BTC"),
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .map { it.asset }
                        .toSet(),
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a provider code with multiple public candidates waits for a person`() =
        runTest {
            withInMemoryLedger { database ->
                val first =
                    AssetRecord(
                        names = listOf(Fact("Terra Classic")),
                        identifiers = listOf(Fact(AssetIdentifier.Ticker("LUNA")), Fact(AssetIdentifier.Other("Chain id", "classic"))),
                    )
                val second =
                    AssetRecord(
                        names = listOf(Fact("Terra")),
                        identifiers = listOf(Fact(AssetIdentifier.Ticker("LUNA")), Fact(AssetIdentifier.Other("Chain id", "new"))),
                    )
                assertTrue(database.applyRequest(ImportRequest(listOf(catalogue(listOf(first, second))), TIME)).changed)
                val input =
                    withAsset(
                        "Exchange",
                        "Wallet",
                        "-1",
                        AssetRecord(identifiers = listOf(Fact(AssetIdentifier.ProviderCode("Exchange asset code", "LUNA")))),
                    )
                assertTrue(database.applyRequest(ImportRequest(listOf(input), TIME)).changed)
                assertTrue(
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertEquals(
                    "Unresolved asset",
                    database.read.ledgerQueries
                        .setAsideRecords()
                        .awaitAsOne()
                        .reason,
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `different providers recognise an otherwise unknown code as one asset`() =
        runTest {
            for (reverse in listOf(false, true)) {
                withInMemoryLedger { database ->
                    val sent =
                        withAsset(
                            "Exchange",
                            "Wallet",
                            "-2",
                            AssetRecord(identifiers = listOf(Fact(AssetIdentifier.ProviderCode("Exchange code", "ABC")))),
                        )
                    val received =
                        withAsset(
                            "Wallet",
                            "Exchange",
                            "2",
                            AssetRecord(identifiers = listOf(Fact(AssetIdentifier.ProviderCode("Wallet code", "ABC")))),
                        )
                    for (file in if (reverse) listOf(received, sent) else listOf(sent, received)) {
                        assertTrue(database.applyRequest(ImportRequest(listOf(file), TIME)).changed)
                    }
                    assertEquals(
                        1,
                        database.read.entitiesQueries
                            .entitiesOfKind("ASSET")
                            .awaitAsList()
                            .size,
                    )
                    assertEquals(
                        1,
                        database.read.ledgerQueries
                            .matchedRecords()
                            .awaitAsList()
                            .map { it.transaction_id }
                            .distinct()
                            .size,
                    )
                    assertEquals(
                        setOf("ABC"),
                        database.testReads.ledgerReadsQueries
                            .allLegs()
                            .awaitAsList()
                            .map { it.asset }
                            .toSet(),
                    )
                    assertTrue(database.integrityProblems().isEmpty())
                }
            }
        }

    @Test
    fun `a code with competing exclusive provider ids cannot select the first import`() =
        runTest {
            withInMemoryLedger { database ->
                fun coin(id: String): AssetRecord =
                    AssetRecord(
                        identifiers =
                            listOf(
                                Fact(AssetIdentifier.ProviderCode("Koinly asset code", "LUNA", shareable = true)),
                                Fact(AssetIdentifier.Other("Koinly asset id", id)),
                            ),
                    )
                val first = withAsset("First", "Wallet", "-2", coin("3960"))
                val second = withAsset("Second", "Wallet", "-3", coin("6089"))
                assertTrue(database.applyRequest(ImportRequest(listOf(first), TIME)).changed)
                assertTrue(database.applyRequest(ImportRequest(listOf(second), TIME)).changed)
                assertEquals(
                    2,
                    database.read.ledgerQueries
                        .setAsideRecords()
                        .awaitAsList()
                        .size,
                )
                assertTrue(
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    private fun withAsset(
        account: String,
        counterparty: String,
        amount: String,
        asset: AssetRecord,
    ): FileBatch {
        val input = file(account, counterparty, amount)
        val records = input.batch.records.map { record -> record.copy(lines = record.lines.map { it.copy(asset = asset) }) }
        return FileBatch(input.fileName, input.rows, input.batch.copy(records = records), input.original)
    }

    private fun catalogue(assets: List<AssetRecord>): FileBatch =
        FileBatch(
            "catalogue.csv",
            emptyMap(),
            ImportBatch(
                SourceKey("catalogue"),
                producedAt = TIME.time,
                reading = Reading("Catalogue"),
                records = emptyList(),
                entities = assets,
                catalogue = true,
            ),
            byteArrayOf(1),
        )
}
