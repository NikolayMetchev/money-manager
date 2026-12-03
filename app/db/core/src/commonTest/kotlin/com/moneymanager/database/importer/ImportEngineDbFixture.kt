package com.moneymanager.database.importer
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.importengineapi.AccountMatchKey
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.DedupePolicy
import com.moneymanager.importengineapi.ImportAccountIntent
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportPassThrough
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importengineapi.LocalAccountKey
import com.moneymanager.importengineapi.personalCounterpartyKey
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.createAccount
import kotlinx.coroutines.flow.first
import kotlin.time.Instant

internal abstract class ImportEngineDbFixture : DbTest() {
    protected val baseTime = Instant.fromEpochMilliseconds(1_700_000_000_000)

    protected suspend fun gbp(): Currency =
        repositories.currencyRepository
            .getAllCurrencies()
            .first()
            .first { it.code == "GBP" }

    protected suspend fun createSourceAccount(): AccountId {
        repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Checking", openingDate = baseTime))
        return repositories.accountRepository
            .getAllAccounts()
            .first()
            .first { it.name == "Checking" }
            .id
    }

    protected fun batchWithCounterparty(
        sourceId: AccountId,
        currency: Currency,
        description: String,
        source: Source,
        counterpartyKey: String = "coffee-shop",
        counterpartyName: String = "Coffee Shop",
    ): ImportBatch {
        val counterparty = LocalAccountKey(counterpartyKey)
        return ImportBatch(
            transfers =
                listOf(
                    ImportTransfer(
                        rowKey = ImportRowKey.CsvRow(0),
                        fromAccount = AccountRef.Existing(sourceId),
                        toAccount = AccountRef.Local(counterparty),
                        source = source,
                        timestamp = baseTime,
                        description = description,
                        amount = Money(500, currency),
                    ),
                ),
            dedupePolicy = DedupePolicy.FuzzyAllFields(),
            accountsToCreate =
                listOf(
                    ImportAccountIntent(
                        key = counterparty,
                        match = AccountMatchKey.ByName(counterpartyName),
                        name = counterpartyName,
                        openingDate = baseTime,
                        source = source,
                    ),
                ),
        )
    }

    /**
     * An API counterparty intent: matched by the provider's external id, carrying it as an attribute.
     * [sortCode] + [accountNumber] give it a bank identity, marking it a real bank account rather than
     * a merchant.
     */
    protected fun counterpartyByExternalId(
        key: LocalAccountKey,
        name: String,
        externalId: String,
        sortCode: String? = null,
        accountNumber: String? = null,
    ): ImportAccountIntent {
        val externalIdType = AttributeTypeId(WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_ID)
        val attributes = mutableListOf(NewAttribute(externalIdType, externalId))
        if (sortCode != null && accountNumber != null) {
            attributes += bankIdentityAttrs(sortCode, accountNumber)
        }
        return ImportAccountIntent(
            key = key,
            match = AccountMatchKey.ByExternalId(externalIdType, externalId),
            name = name,
            openingDate = baseTime,
            source = Source.SampleGenerator,
            attributes = attributes,
        )
    }

    /** A bank identity as the API importer writes it: both halves sharing the natural-key group. */
    protected fun bankIdentityAttrs(
        sortCode: String,
        accountNumber: String,
    ): List<NewAttribute> {
        val group = personalCounterpartyKey(sortCode, accountNumber)
        return listOf(
            NewAttribute(AttributeTypeId(WellKnownIds.ACCOUNT_SORT_CODE_ATTR_TYPE_ID), sortCode, group),
            NewAttribute(AttributeTypeId(WellKnownIds.ACCOUNT_ACCOUNT_NUMBER_ATTR_TYPE_ID), accountNumber, group),
        )
    }

    protected suspend fun accountsNamed(name: String): Int =
        repositories.accountRepository
            .getAllAccounts()
            .first()
            .count { it.name == name }

    protected fun batchWithAttributes(
        sourceId: AccountId,
        currency: Currency,
        source: Source,
        attributes: List<NewAttribute>,
        description: String = "Coffee",
    ): ImportBatch =
        batchWithCounterparty(sourceId, currency, description, source).let { base ->
            base.copy(transfers = base.transfers.map { it.copy(attributes = attributes) })
        }

    /** A pass-through row: the funding leg card <-> Curve plus the [ImportPassThrough] spend leg. */
    protected fun passThroughRow(
        rowIndex: Long,
        cardId: AccountId,
        curve: LocalAccountKey,
        merchant: LocalAccountKey,
        amount: Money,
        timestamp: Instant,
        description: String,
        incoming: Boolean,
        merchantName: String = "Navan",
    ) = ImportTransfer(
        rowKey = ImportRowKey.CsvRow(rowIndex),
        fromAccount = if (incoming) AccountRef.Local(curve) else AccountRef.Existing(cardId),
        toAccount = if (incoming) AccountRef.Existing(cardId) else AccountRef.Local(curve),
        source = Source.SampleGenerator,
        timestamp = timestamp,
        description = description,
        amount = amount,
        passThrough =
            ImportPassThrough(
                conduits = listOf(AccountRef.Local(curve)),
                merchantTarget = AccountRef.Local(merchant),
                amount = amount,
                spendDescriptions = listOf(merchantName),
                relationshipTypeId = RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                incoming = incoming,
            ),
    )

    protected fun passThroughAccountIntents(
        curve: LocalAccountKey,
        merchant: LocalAccountKey,
        merchantName: String = "Navan",
    ) = listOf(
        ImportAccountIntent(
            key = curve,
            match = AccountMatchKey.ByName("Curve"),
            name = "Curve",
            openingDate = baseTime,
            source = Source.SampleGenerator,
        ),
        ImportAccountIntent(
            key = merchant,
            match = AccountMatchKey.ByName(merchantName),
            name = merchantName,
            openingDate = baseTime,
            source = Source.SampleGenerator,
        ),
    )

    /** The next leg linked FROM [fundingId] via its outgoing pass-through relationship (chains walk leg by leg). */
    protected suspend fun spendLegOf(fundingId: TransferId): TransferId =
        repositories.relationshipRepository
            .getByTransaction(fundingId)
            .first()
            .single { it.relationshipType.name == "pass-through" && it.primary == fundingId }
            .related as TransferId

    protected suspend fun reversalLinksOf(transferId: TransferId) =
        repositories.relationshipRepository
            .getByTransaction(transferId)
            .first()
            .filter { it.relationshipType.name == WellKnownIds.REVERSAL_RELATIONSHIP_TYPE_NAME }
}
