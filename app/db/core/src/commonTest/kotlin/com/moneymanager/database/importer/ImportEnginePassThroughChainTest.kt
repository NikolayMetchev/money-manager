package com.moneymanager.database.importer
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.importengineapi.AccountMatchKey
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.DedupePolicy
import com.moneymanager.importengineapi.ImportAccountIntent
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportConversion
import com.moneymanager.importengineapi.ImportPassThrough
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importengineapi.LocalAccountKey
import com.moneymanager.test.database.upsertCurrencyByCode
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal class ImportEnginePassThroughChainTest : ImportEngineDbFixture() {
    @Test
    fun conversion_isBookedAsATradeOnTheOwnAccount_excludedWithItsTransfer_andOnlyOnce() =
        runDbTest {
            val checkingId = createSourceAccount()
            val gbp = gbp()
            repositories.currencyRepository.upsertCurrencyByCode("USD", "US Dollar")
            val usd =
                repositories.currencyRepository
                    .getAllCurrencies()
                    .first()
                    .first { it.code == "USD" }
            val excluded = AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID)

            // A USD 13.84 purchase the GBP account settled as GBP 10.98, and a declined one.
            fun payment(
                row: Long,
                declined: Boolean,
            ) = ImportTransfer(
                rowKey = ImportRowKey.CsvRow(row),
                fromAccount = AccountRef.Existing(checkingId),
                toAccount = AccountRef.Local(LocalAccountKey("uber")),
                source = Source.SampleGenerator,
                timestamp = baseTime + row.hours,
                description = "Uber",
                amount = Money.fromDisplayValue(BigDecimal("13.84"), usd),
                attributes = if (declined) listOf(NewAttribute(excluded, "declined")) else emptyList(),
                conversion = ImportConversion(settled = Money.fromDisplayValue(BigDecimal("10.98"), gbp), incoming = false),
            )

            suspend fun importBoth() =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers = listOf(payment(0, declined = false), payment(1, declined = true)),
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = LocalAccountKey("uber"),
                                    match = AccountMatchKey.ByName("Uber"),
                                    name = "Uber",
                                    openingDate = baseTime,
                                    source = Source.SampleGenerator,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.FuzzyAllFields(),
                    ),
                )
            importBoth()
            importBoth()

            val trades =
                repositories.tradeRepository
                    .getTradesByAccount(checkingId)
                    .first()
                    .sortedBy { it.timestamp }
            assertEquals(2, trades.size, "one conversion per payment, and none again for the re-imported duplicates")
            trades.forEach {
                assertEquals(checkingId, it.fromAccountId)
                assertEquals(checkingId, it.toAccountId)
                assertEquals("GBP", it.from.asset.code)
                assertEquals("USD", it.to.asset.code)
            }
            assertTrue(
                repositories.tradeRepository
                    .getAttributes(trades[0].id)
                    .first()
                    .none { it.attributeType.id == excluded },
            )
            assertEquals(
                "declined",
                repositories.tradeRepository
                    .getAttributes(trades[1].id)
                    .first()
                    .single { it.attributeType.id == excluded }
                    .value,
                "the declined payment's conversion is excluded with it",
            )
        }

    @Test
    fun passThrough_expandsIntoTwoLinkedLegs_conduitNetsToZero() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(1010, currency)

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                // The funding leg: card -> Curve. The engine synthesises the spend leg
                                // (Curve -> merchant) from [passThrough] and links the two.
                                ImportTransfer(
                                    rowKey = ImportRowKey.CsvRow(0),
                                    fromAccount = AccountRef.Existing(cardId),
                                    toAccount = AccountRef.Local(curve),
                                    source = source,
                                    timestamp = baseTime,
                                    description = "Curve",
                                    amount = amount,
                                    passThrough =
                                        ImportPassThrough(
                                            conduits = listOf(AccountRef.Local(curve)),
                                            merchantTarget = AccountRef.Local(merchant),
                                            amount = amount,
                                            spendDescriptions = listOf("National Lottery"),
                                            relationshipTypeId =
                                                RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                                        ),
                                ),
                            ),
                        dedupePolicy = DedupePolicy.FuzzyAllFields(),
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = curve,
                                    match = AccountMatchKey.ByName("Curve"),
                                    name = "Curve",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = merchant,
                                    match = AccountMatchKey.ByName("National Lottery"),
                                    name = "National Lottery",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                            ),
                    ),
                )

            // Only the funding leg counts as an imported transfer (the spend leg is interleaved like a fee).
            assertEquals(2, result.accountsCreated)
            assertEquals(1, result.transfersImported)

            val accounts = repositories.accountRepository.getAllAccounts().first()
            val curveId = accounts.first { it.name == "Curve" }.id
            val merchantId = accounts.first { it.name == "National Lottery" }.id

            // The conduit nets to zero: one leg in (card -> Curve), one out (Curve -> merchant).
            val curveRows = repositories.transactionRepository.getTransactionsByAccount(curveId).first()
            assertEquals(2, curveRows.size)
            val curveNet =
                curveRows.fold(BigInteger.ZERO) { acc, t ->
                    acc +
                        when (curveId) {
                            t.targetAccountId -> t.amount.amount
                            t.sourceAccountId -> -t.amount.amount
                            else -> BigInteger.ZERO
                        }
                }
            assertEquals(BigInteger.ZERO, curveNet)

            // The merchant receives the spend exactly once.
            val merchantRows = repositories.transactionRepository.getTransactionsByAccount(merchantId).first()
            assertEquals(1, merchantRows.size)

            // The funding leg (id1) links to the spend leg (id2) via the pass-through relationship.
            val fundingId = result.createdTransferIds.getValue(ImportRowKey.CsvRow(0))
            val relationship =
                repositories.relationshipRepository
                    .getByTransaction(fundingId)
                    .first()
                    .single()
            assertEquals(fundingId, relationship.primary)
            assertEquals("pass-through", relationship.relationshipType.name)
        }

    @Test
    fun passThrough_spendLegFollowsTheFundingLegsExclusionOnReimport() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val excluded = AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID)

            // The same row twice: first reported deleted (excluded), then un-deleted. The source owns the
            // excluded attribute, so the re-import drops it — and the spend leg must follow.
            suspend fun importRow(deleted: Boolean) =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                ImportTransfer(
                                    rowKey = ImportRowKey.CsvRow(0),
                                    fromAccount = AccountRef.Existing(cardId),
                                    toAccount = AccountRef.Local(LocalAccountKey("curve")),
                                    source = Source.SampleGenerator,
                                    timestamp = baseTime,
                                    description = "Curve",
                                    amount = Money(1010, currency),
                                    attributes = if (deleted) listOf(NewAttribute(excluded, "deleted")) else emptyList(),
                                    ownedAttributes = mapOf(excluded to setOf("deleted")),
                                    passThrough =
                                        ImportPassThrough(
                                            conduits = listOf(AccountRef.Local(LocalAccountKey("curve"))),
                                            merchantTarget = AccountRef.Local(LocalAccountKey("merchant")),
                                            amount = Money(1010, currency),
                                            spendDescriptions = listOf("National Lottery"),
                                            relationshipTypeId = RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                                        ),
                                ),
                            ),
                        dedupePolicy = DedupePolicy.FuzzyAllFields(),
                        accountsToCreate =
                            listOf("curve" to "Curve", "merchant" to "National Lottery").map { [key, name] ->
                                ImportAccountIntent(
                                    key = LocalAccountKey(key),
                                    match = AccountMatchKey.ByName(name),
                                    name = name,
                                    openingDate = baseTime,
                                    source = Source.SampleGenerator,
                                )
                            },
                    ),
                )

            suspend fun spendLegExcluded(): Boolean {
                val merchantId =
                    repositories.accountRepository
                        .getAllAccounts()
                        .first()
                        .first { it.name == "National Lottery" }
                        .id
                val spend =
                    repositories.transactionRepository
                        .getTransactionsByAccount(merchantId)
                        .first()
                        .single()
                return spend.attributes.any { it.attributeType.id == excluded }
            }

            importRow(deleted = true)
            assertTrue(spendLegExcluded(), "a deleted row's spend leg is excluded with it")

            importRow(deleted = false)
            assertEquals(false, spendLegExcluded(), "un-deleting the row brings its spend leg back")
        }

    @Test
    fun passThrough_chainExpandsIntoLinkedLegs_everyConduitNetsToZero() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator
            val curve = LocalAccountKey("curve")
            val paypal = LocalAccountKey("paypal")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(2700, currency)

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                // Funding leg card -> Curve; the engine synthesises Curve -> PayPal and
                                // PayPal -> merchant, chained via pass-through relationships.
                                ImportTransfer(
                                    rowKey = ImportRowKey.CsvRow(0),
                                    fromAccount = AccountRef.Existing(cardId),
                                    toAccount = AccountRef.Local(curve),
                                    source = source,
                                    timestamp = baseTime,
                                    description = "CRV*PAYPAL *THEPIHUT 0",
                                    amount = amount,
                                    passThrough =
                                        ImportPassThrough(
                                            conduits = listOf(AccountRef.Local(curve), AccountRef.Local(paypal)),
                                            merchantTarget = AccountRef.Local(merchant),
                                            amount = amount,
                                            spendDescriptions = listOf("PAYPAL *THEPIHUT 0", "THEPIHUT 0"),
                                            relationshipTypeId =
                                                RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                                        ),
                                ),
                            ),
                        dedupePolicy = DedupePolicy.FuzzyAllFields(),
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = curve,
                                    match = AccountMatchKey.ByName("Curve"),
                                    name = "Curve",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = paypal,
                                    match = AccountMatchKey.ByName("PayPal"),
                                    name = "PayPal",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = merchant,
                                    match = AccountMatchKey.ByName("THEPIHUT 0"),
                                    name = "THEPIHUT 0",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                            ),
                    ),
                )

            assertEquals(3, result.accountsCreated)
            assertEquals(1, result.transfersImported)

            val accounts = repositories.accountRepository.getAllAccounts().first()
            val curveId = accounts.first { it.name == "Curve" }.id
            val paypalId = accounts.first { it.name == "PayPal" }.id
            val merchantId = accounts.first { it.name == "THEPIHUT 0" }.id

            // Every intermediate conduit nets to zero; the merchant receives the spend exactly once.
            for (conduitId in listOf(curveId, paypalId)) {
                val rows = repositories.transactionRepository.getTransactionsByAccount(conduitId).first()
                assertEquals(2, rows.size)
                val net =
                    rows.fold(BigInteger.ZERO) { acc, t ->
                        acc +
                            when (conduitId) {
                                t.targetAccountId -> t.amount.amount
                                t.sourceAccountId -> -t.amount.amount
                                else -> BigInteger.ZERO
                            }
                    }
                assertEquals(BigInteger.ZERO, net)
            }
            val merchantRows = repositories.transactionRepository.getTransactionsByAccount(merchantId).first()
            assertEquals(1, merchantRows.size)

            // Relationships chain main -> leg1 -> leg2 (each id1 links to the next leg as id2).
            val fundingId2 = result.createdTransferIds.getValue(ImportRowKey.CsvRow(0))
            val leg1 = spendLegOf(fundingId2)
            val leg2 = spendLegOf(leg1)
            val leg1Transfer = repositories.transactionRepository.getTransactionById(leg1.id).first()
            val leg2Transfer = repositories.transactionRepository.getTransactionById(leg2.id).first()
            assertEquals("PAYPAL *THEPIHUT 0", leg1Transfer?.description)
            assertEquals(curveId, leg1Transfer?.sourceAccountId)
            assertEquals(paypalId, leg1Transfer?.targetAccountId)
            assertEquals("THEPIHUT 0", leg2Transfer?.description)
            assertEquals(paypalId, leg2Transfer?.sourceAccountId)
            assertEquals(merchantId, leg2Transfer?.targetAccountId)
        }

    @Test
    fun passThrough_chainCancellation_linksEachLegToItsOriginal() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator
            val curve = LocalAccountKey("curve")
            val paypal = LocalAccountKey("paypal")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(2700, currency)

            fun chainRow(
                rowIndex: Long,
                timestamp: Instant,
                description: String,
                incoming: Boolean,
            ) = ImportTransfer(
                rowKey = ImportRowKey.CsvRow(rowIndex),
                fromAccount = if (incoming) AccountRef.Local(curve) else AccountRef.Existing(cardId),
                toAccount = if (incoming) AccountRef.Existing(cardId) else AccountRef.Local(curve),
                source = source,
                timestamp = timestamp,
                description = description,
                amount = amount,
                passThrough =
                    ImportPassThrough(
                        conduits = listOf(AccountRef.Local(curve), AccountRef.Local(paypal)),
                        merchantTarget = AccountRef.Local(merchant),
                        amount = amount,
                        spendDescriptions = listOf("PAYPAL *THEPIHUT 0", "THEPIHUT 0"),
                        relationshipTypeId = RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                        incoming = incoming,
                    ),
            )

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                chainRow(0, baseTime, "CRV*PAYPAL *THEPIHUT 0", incoming = false),
                                chainRow(1, baseTime.plus(1.hours), "Cancellation: Crv*Paypal *Thepihut 0", incoming = true),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = curve,
                                    match = AccountMatchKey.ByName("Curve"),
                                    name = "Curve",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = paypal,
                                    match = AccountMatchKey.ByName("PayPal"),
                                    name = "PayPal",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = merchant,
                                    match = AccountMatchKey.ByName("THEPIHUT 0"),
                                    name = "THEPIHUT 0",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                            ),
                    ),
                )
            assertEquals(2, result.transfersImported)

            val chargeLeg1 = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val chargeLeg2 = spendLegOf(chargeLeg1)
            val cancelLeg1 = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(1)))
            val cancelLeg2 = spendLegOf(cancelLeg1)

            // Each cancellation leg reverses the corresponding original leg (per-hop pairing), and
            // every chain account nets to zero across charge + cancellation.
            val cancelLeg1Reversal = reversalLinksOf(cancelLeg1).single()
            assertEquals(cancelLeg1, cancelLeg1Reversal.primary)
            assertEquals(chargeLeg1, cancelLeg1Reversal.related)
            val cancelLeg2Reversal = reversalLinksOf(cancelLeg2).single()
            assertEquals(cancelLeg2, cancelLeg2Reversal.primary)
            assertEquals(chargeLeg2, cancelLeg2Reversal.related)

            val accounts = repositories.accountRepository.getAllAccounts().first()
            for (name in listOf("Curve", "PayPal", "THEPIHUT 0")) {
                val accountId = accounts.first { it.name == name }.id
                val net =
                    repositories.transactionRepository
                        .getTransactionsByAccount(accountId)
                        .first()
                        .fold(BigInteger.ZERO) { acc, t ->
                            acc +
                                when (accountId) {
                                    t.targetAccountId -> t.amount.amount
                                    t.sourceAccountId -> -t.amount.amount
                                    else -> BigInteger.ZERO
                                }
                        }
                assertEquals(BigInteger.ZERO, net, "account $name should net to zero")
            }

            // The originals are consumed: a second identical cancellation finds nothing to reverse.
            // The account intents resolve to the already-created accounts by name (nothing new is made).
            val second =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(chainRow(2, baseTime.plus(2.hours), "Cancellation: Crv*Paypal *Thepihut 0", incoming = true)),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = curve,
                                    match = AccountMatchKey.ByName("Curve"),
                                    name = "Curve",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = paypal,
                                    match = AccountMatchKey.ByName("PayPal"),
                                    name = "PayPal",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = merchant,
                                    match = AccountMatchKey.ByName("THEPIHUT 0"),
                                    name = "THEPIHUT 0",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                            ),
                    ),
                )
            val secondCancelLeg1 = spendLegOf(second.createdTransferIds.getValue(ImportRowKey.CsvRow(2)))
            val secondCancelLeg2 = spendLegOf(secondCancelLeg1)
            assertEquals(emptyList(), reversalLinksOf(secondCancelLeg1))
            assertEquals(emptyList(), reversalLinksOf(secondCancelLeg2))
        }
}
