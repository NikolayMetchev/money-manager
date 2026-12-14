package com.moneymanager.importengineapi

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.ApiRequestId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Auditable
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.JsonPath
import com.moneymanager.domain.model.MergeId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.NewRelationship
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.observation.ImportGroupKey
import com.moneymanager.domain.model.observation.ImportRecordKey
import kotlin.jvm.JvmInline
import kotlin.time.Instant

/**
 * The kind of write an intent describes. Defaults to [CREATE] everywhere so the import producers
 * (CSV/QIF/API), which only ever create, are unaffected; manual edits set [UPDATE]/[DELETE].
 */
enum class ImportOperation { CREATE, UPDATE, DELETE }

/** An intent declaring one write on an entity; [operation] selects create/update/delete. */
interface WriteIntent {
    val operation: ImportOperation
}

/**
 * Computes the unique-identifier dedupe key for an existing (database) transfer, so the engine can
 * compare it against incoming [ImportTransfer.uniqueKey] values. The keys are strategy-defined (e.g.
 * CSV column names, API field names), so only the builder knows how to derive them — this lets the
 * engine own dedupe while the builder owns the key definition. Required for [DedupePolicy.UniqueIdentifier].
 */
fun interface ExistingUniqueKeyExtractor {
    fun extract(transfer: Transfer): Map<String, String>?
}

/**
 * Computes the API transaction id for an existing (database) transfer, so [DedupePolicy.ApiMultiKey]
 * can match incoming [ImportTransfer.apiId] values. Required for [DedupePolicy.ApiMultiKey].
 */
fun interface ExistingApiIdExtractor {
    fun extract(transfer: Transfer): String?
}

/** Builder-chosen placeholder identity for an account created in this batch, before DB ids exist. */
@JvmInline
value class LocalAccountKey(
    val value: String,
)

/** Builder-chosen placeholder identity for a person created in this batch, before DB ids exist. */
@JvmInline
value class LocalPersonKey(
    val value: String,
)

/** Builder-chosen placeholder identity for a category created in this batch, before DB ids exist. */
@JvmInline
value class LocalCategoryKey(
    val value: String,
)

/** A reference to an account: an already-resolved DB id, or a key into [ImportBatch.accountsToCreate]. */
sealed interface AccountRef {
    data class Existing(
        val id: AccountId,
    ) : AccountRef

    data class Local(
        val key: LocalAccountKey,
    ) : AccountRef
}

/** How the engine decides whether an account already exists before creating it. */
sealed interface AccountMatchKey {
    /** Match an existing account by exact name (CSV/QIF). */
    data class ByName(
        val name: String,
    ) : AccountMatchKey

    /**
     * Match by an external-id attribute value (API source accounts + counterparties). With [reusedByName] off the value
     * alone identifies the account (a payer's IBAN): a same-named account created earlier in the batch is never reused
     * for it, so two people of one name with different IBANs each keep an account holding theirs.
     */
    data class ByExternalId(
        val typeId: AttributeTypeId,
        val value: String,
        val reusedByName: Boolean = true,
    ) : AccountMatchKey

    /** Match (and consolidate onto) a single account per built-in type value, e.g. ATM (API). */
    data class ByBuiltInType(
        val typeId: AttributeTypeId,
        val value: String,
    ) : AccountMatchKey

    /** Match a personal counterparty by a stable identity key (API). */
    data class ByPersonalCounterparty(
        val key: String,
    ) : AccountMatchKey

    /**
     * The fee account of [account]: the account whose `fee-account-for` attribute
     * ([com.moneymanager.domain.model.WellKnownIds.ACCOUNT_FEE_ACCOUNT_FOR_ATTR_TYPE_ID]) names it. When none does, an
     * account named "<account's name> Fees" that is no other account's fee account is tagged and reused, else one is
     * created under that name. The intent needs no name; [account] may be a [AccountRef.Local] of the same batch.
     */
    data class FeeAccountOf(
        val account: AccountRef,
    ) : AccountMatchKey

    /** Never reuse — always create a new account. */
    data object AlwaysCreate : AccountMatchKey
}

/**
 * An account to create during import (if not already matched). [match] tells the engine how to look
 * for an existing account first; [attributes] are written on creation (e.g. external-id, built-in type).
 */
data class ImportAccountIntent(
    val key: LocalAccountKey,
    /** Where this account came from (e.g. the import as a whole, or the API accounts node). */
    override val source: Source,
    val match: AccountMatchKey = AccountMatchKey.AlwaysCreate,
    val name: String? = null,
    val openingDate: Instant? = null,
    val categoryId: Long = Category.UNCATEGORIZED_ID,
    val attributes: List<NewAttribute> = emptyList(),
    /**
     * When this intent reuses (adopts) a pre-existing account via the bank-identity fallback, whether to
     * re-point that account onto this intent — renaming it and adding this intent's attributes (e.g. the
     * provider external id). Set for own/source accounts so they take over a counterparty another provider
     * created for the same real account; left false for counterparties, which merge in silently without
     * renaming the account they merge into.
     */
    val adoptOnBankMatch: Boolean = false,
    /** [ImportOperation.CREATE] (default), or UPDATE/DELETE of [existingId]. */
    override val operation: ImportOperation = ImportOperation.CREATE,
    /** The account to UPDATE/DELETE (required for those operations). */
    val existingId: AccountId? = null,
    /** UPDATE: the new account row (null to change only attributes), passed straight to the repository. */
    val account: Account? = null,
    /** UPDATE: attribute rows to remove. */
    val deletedAttributeIds: Set<Long> = emptySet(),
    /** UPDATE: existing attribute rows to change (id -> new value). */
    val updatedAttributes: Map<Long, NewAttribute> = emptyMap(),
) : Auditable,
    WriteIntent

/** How the engine decides whether a person already exists before creating them. */
sealed interface PersonMatchKey {
    /**
     * Match by an external-id attribute value. [nameKeyFallback], when set, lets the engine fall back to
     * a normalised-name match if no person carries the external id (cross-provider matching), backfilling
     * the external id onto the matched person so a later import resolves them by id. This mirrors the API
     * importer's identity chain (provider id, then name) without losing the id when matched by name.
     */
    data class ByExternalId(
        val typeId: AttributeTypeId,
        val value: String,
        val nameKeyFallback: String? = null,
    ) : PersonMatchKey

    /** Match by a normalised full-name key. */
    data class ByNameKey(
        val nameKey: String,
    ) : PersonMatchKey
}

data class ImportPersonIntent(
    val key: LocalPersonKey,
    /** Where this person came from (e.g. the import as a whole, or the API node the holder came from). */
    override val source: Source,
    val match: PersonMatchKey = PersonMatchKey.ByNameKey(""),
    val firstName: String? = null,
    val middleName: String? = null,
    val lastName: String? = null,
    val attributes: List<NewAttribute> = emptyList(),
    /** [ImportOperation.CREATE] (default), or UPDATE/DELETE of [existingId]. */
    override val operation: ImportOperation = ImportOperation.CREATE,
    /** The person to UPDATE/DELETE (required for those operations). */
    val existingId: PersonId? = null,
    /** UPDATE: the new person row (null to change only attributes), passed straight to the repository. */
    val person: Person? = null,
    /** UPDATE: attribute rows to remove. */
    val deletedAttributeIds: Set<Long> = emptySet(),
    /** UPDATE: existing attribute rows to change (id -> new value). */
    val updatedAttributes: Map<Long, NewAttribute> = emptyMap(),
) : Auditable,
    WriteIntent

data class ImportOwnershipIntent(
    /** Where this ownership link came from (e.g. the import as a whole, or the API node it came from). */
    override val source: Source,
    /** CREATE: the person, as a batch-local key (resolved against created people). */
    val personKey: LocalPersonKey? = null,
    /** CREATE: the person, when already persisted (the UI add-owner case). */
    val existingPersonId: PersonId? = null,
    /** CREATE: the account (an existing id, or a batch-local key). */
    val account: AccountRef? = null,
    /** [ImportOperation.CREATE] (default) or DELETE of [existingId]. Ownerships have no UPDATE. */
    override val operation: ImportOperation = ImportOperation.CREATE,
    /** DELETE: the ownership row id. */
    val existingId: Long? = null,
) : Auditable,
    WriteIntent

/**
 * A category to create/update/delete. [key] lets a CREATE's generated id be read back from
 * [ImportResult.createdCategoryIds]; [existingId] targets the row for UPDATE/DELETE.
 */
data class ImportCategoryIntent(
    val key: LocalCategoryKey,
    override val source: Source,
    val name: String? = null,
    val parentId: Long? = null,
    override val operation: ImportOperation = ImportOperation.CREATE,
    val existingId: Long? = null,
    /** UPDATE: the new category row, passed straight to the repository. */
    val category: Category? = null,
) : Auditable,
    WriteIntent

/** Builder-chosen placeholder identity for a currency created in this batch, before DB ids exist. */
@JvmInline
value class LocalCurrencyKey(
    val value: String,
)

/**
 * A currency to create/update/delete. CREATE upserts by [code] (existing code is updated to [name]);
 * the resulting id is read back from [ImportResult.createdCurrencyIds] via [key]. [existingId]/[currency]
 * target the row for UPDATE; [existingId] for DELETE.
 */
data class ImportCurrencyIntent(
    val key: LocalCurrencyKey,
    override val source: Source,
    val code: String? = null,
    val name: String? = null,
    /** CREATE: the ISO minor unit, if known. */
    val fractionDigits: Int? = null,
    override val operation: ImportOperation = ImportOperation.CREATE,
    val existingId: CurrencyId? = null,
    /** UPDATE: the new currency row, passed straight to the repository. */
    val currency: Currency? = null,
) : Auditable,
    WriteIntent

/** Builder-chosen placeholder identity for a crypto asset created in this batch, before DB ids exist. */
@JvmInline
value class LocalCryptoKey(
    val value: String,
)

/**
 * A crypto asset to create/update/delete. CREATE upserts by [code] (ticker) at the fixed 18-decimal
 * crypto scale; the default name comes from the crypto registry. The resulting id is read back from
 * [ImportResult.createdCryptoIds] via [key]. [existingId]/[crypto] target the row for UPDATE;
 * [existingId] for DELETE.
 */
data class ImportCryptoIntent(
    val key: LocalCryptoKey,
    override val source: Source,
    val code: String? = null,
    val name: String? = null,
    override val operation: ImportOperation = ImportOperation.CREATE,
    val existingId: CryptoId? = null,
    /** UPDATE: the new crypto row, passed straight to the repository. */
    val crypto: CryptoAsset? = null,
) : Auditable,
    WriteIntent

/** Builder-chosen placeholder identity for a trade created in this batch, before DB ids exist. */
@JvmInline
value class LocalTradeKey(
    val value: String,
)

/**
 * A cross-asset exchange to create: [fromAmount] leaves [fromAccountId] and [toAmount] enters
 * [toAccountId], where the two [Money] legs may be denominated in different assets. The engine
 * allocates a `transaction_id`, inserts the trade, and records provenance; the resulting id is read
 * back from [ImportResult.createdTradeIds] via [key].
 *
 * [operation] also supports DELETE (of [existingId]) — used by API re-import to remove a session's
 * own trades before re-running the import under a changed strategy. UPDATE is not supported: trades
 * re-create identically on re-run, so re-import always deletes and recreates rather than updating.
 */
data class ImportTradeIntent(
    val key: LocalTradeKey,
    val source: Source,
    val timestamp: Instant? = null,
    val description: String? = null,
    val fromAccountId: AccountId? = null,
    val fromAmount: Money? = null,
    val toAccountId: AccountId? = null,
    val toAmount: Money? = null,
    override val operation: ImportOperation = ImportOperation.CREATE,
    /** The trade to DELETE (required for that operation). */
    val existingId: TradeId? = null,
    /**
     * Set on the trade once it is created, or on the identical trade it dedupes onto (the same movement
     * re-imported) — e.g. the source's id, or `excluded` for a trade the source deleted. Not applied when
     * a cross-source reconcile suppresses the trade: that trade belongs to another source.
     */
    val attributes: List<NewAttribute> = emptyList(),
    /** As [ImportTransfer.ownedAttributes]: owned values absent from [attributes] are removed on a dedupe. */
    val ownedAttributes: Map<AttributeTypeId, Set<String>?> = emptyMap(),
    /** The record or group whose observation this trade is (see [observationKey]); null for one nothing staged backs. */
    val owner: ObservationOwnerKey? = null,
    /** The slot of [owner] this trade fills: [ObservationSlot.TRADE], or [ObservationSlot.MANUAL_ENTRY] for a placeholder. */
    val observationSlot: String = ObservationSlot.TRADE,
) : WriteIntent

/** Builder-chosen placeholder identity for an exchange order upserted in this batch. */
@JvmInline
value class LocalOrderKey(
    val value: String,
)

/**
 * An exchange order to upsert, keyed by ([accountId], [orderRef]). Orders are metadata, not
 * transactions: they never move money (their fills — trades — do), but their status/prices change
 * between imports, so the engine creates-or-revises rather than create-only. [tradeKeys] name the
 * fill trades in the same batch to link via `exchange_order_trade`; every key must resolve in
 * [ImportResult.createdTradeIds]. Orders without fills (ACTIVE/CANCELED) import standalone.
 */
data class ImportOrderIntent(
    val key: LocalOrderKey,
    val source: Source,
    val accountId: AccountId,
    val orderRef: String,
    val clientOid: String? = null,
    val side: String,
    val orderType: String? = null,
    val timeInForce: String? = null,
    val status: String? = null,
    val limitPrice: String? = null,
    val quantity: String? = null,
    val avgPrice: String? = null,
    val createdAt: Instant,
    val updatedAt: Instant? = null,
    val tradeKeys: List<LocalTradeKey> = emptyList(),
)

/**
 * A request to merge [deletedId] into [survivingId] (reassign its transfers, then delete it). With [mapDeletedName],
 * imports that name the deleted account go to the survivor from then on (a global account mapping the unmerge removes).
 */
data class AccountMergeRequest(
    val deletedId: AccountId,
    val survivingId: AccountId,
    val mapDeletedName: Boolean = false,
)

/** A request to merge person [deletedId] into [survivingId]: its accounts and attributes move, its name becomes an alias. */
data class PersonMergeRequest(
    val deletedId: PersonId,
    val survivingId: PersonId,
)

/** An edit to a person's aliases (other names imports match to that person). */
sealed interface PersonAliasMutation {
    data class Set(
        val alias: String,
        val personId: PersonId,
    ) : PersonAliasMutation

    data class Remove(
        val alias: String,
    ) : PersonAliasMutation
}

/**
 * A fee charged on a transaction, modelled as its own movement linked to the main transfer via a
 * `fee` [NewRelationship] (main = primary, fee = related). The engine expands this into a second [Transfer]
 * created in the same batch; producers don't allocate ids. The fee is a real movement and counts in
 * balances unless the main transfer is itself excluded (declined/reconciled), in which case it inherits
 * the exclusion so a duplicate's fee isn't double-counted.
 *
 * @property source Where the fee money leaves (typically the main transfer's own account).
 * @property target The consolidated per-provider fee account.
 * @property relationshipTypeId The `fee` relationship type id (supplied by the producer, mirroring how
 *   reconciliation passes its type id via [DedupePolicy]), used to link the fee (related) to its main (primary).
 * @property rowKey Provenance key for the fee movement; when null the engine falls back to the main
 *   transfer's row key. Producers set this to point the audit trail at the fee's own source node (e.g.
 *   the `atm_fees_detailed.fee_amount` JSON node) rather than the whole transaction.
 *
 * Note: unlike [ImportTransfer.source] (which is the provenance [Source]), [ImportFee.source] is the
 * FROM account — a fee inherits the main transfer's provenance at engine time, so it is not [Auditable].
 */
data class ImportFee(
    val source: AccountRef,
    val target: AccountRef,
    val amount: Money,
    val description: String,
    val relationshipTypeId: RelationshipTypeId,
    val rowKey: ImportRowKey? = null,
)

/**
 * The account this transfer's money belongs to settled it in another currency (see
 * `com.moneymanager.domain.model.rules.ForeignAmount`): the transfer moves the foreign amount, and the
 * account converted [settled] into it first — or, when [incoming], converted what it received into
 * [settled]. The account is the transfer's `fromAccount`, or its `toAccount` when [incoming].
 *
 * The engine books the conversion as a trade on that account when it creates the transfer, excluded
 * whenever the transfer is created excluded, so the two are counted (or not) together. A later re-import
 * that only changes the transfer's exclusion does not reach the trade.
 *
 * @property convertedAt When the account converted, if before the transfer moved (a conversion committed at once and
 *   received later); null: at the transfer's time.
 */
data class ImportConversion(
    val settled: Money,
    val incoming: Boolean,
    val convertedAt: Instant? = null,
)

/**
 * A charge routed through a chain of conduit accounts (e.g. card → Curve → PayPal → merchant),
 * modelled as linked movements of the same amount: a funding leg (the transfer's own `fromAccount` →
 * first conduit, built by the producer) and one spend leg per adjacent pair of the chain
 * (C1 → C2, …, Cn → [merchantTarget]), each linked to the previous movement via a
 * [relationshipTypeId] (`pass-through`) relationship. The engine expands the spend legs in the same
 * batch — like [ImportFee], producers don't allocate ids. Every conduit nets to zero, so the spend is
 * counted once (in either direction).
 *
 * This is fully generic: the engine never inspects the merchant text or knows any conduit's name —
 * detection + extraction happen in the importers via [PassThroughDetector] and user-editable config.
 *
 * @property conduits The accounts money passes through, ordered outermost first (resolved by the
 *   producer to real/created accounts); the main transfer's conduit side is `conduits.first()`.
 * @property merchantTarget The real merchant the final spend leg pays.
 * @property amount The charge amount; identical on every leg.
 * @property spendDescriptions One description per spend leg (the remainder after each conduit's prefix
 *   was peeled; the last is the cleaned merchant). The funding leg keeps the main transfer's description.
 * @property relationshipTypeId The `pass-through` relationship type linking each movement (primary) to the
 *   next leg (related).
 * @property rowKey Provenance key for the spend legs; when null the engine falls back to the main row key.
 * @property incoming True for a refund/cancellation arriving back on the card: the funding leg (the main
 *   transfer, built by the producer) is `conduits.first()` → card and each engine spend leg runs
 *   in reverse (C2 → C1, …, [merchantTarget] → Cn).
 */
data class ImportPassThrough(
    val conduits: List<AccountRef>,
    val merchantTarget: AccountRef,
    val amount: Money,
    val spendDescriptions: List<String>,
    val relationshipTypeId: RelationshipTypeId,
    val rowKey: ImportRowKey? = null,
    val incoming: Boolean = false,
) {
    init {
        require(conduits.isNotEmpty()) { "ImportPassThrough needs at least one conduit" }
        require(spendDescriptions.size == conduits.size) {
            "spendDescriptions must have one entry per spend leg (got ${spendDescriptions.size} for ${conduits.size} conduits)"
        }
    }

    /** The conduit the main (funding) transfer moves money to/from. */
    val conduit: AccountRef get() = conduits.first()
}

/**
 * A relationship from the owning [ImportTransfer] (primary) to another transfer **created in the SAME
 * batch**, referenced by its [ImportRowKey] rather than a persisted id. Unlike [NewRelationship]
 * (whose `relatedTransferId` must already exist), this lets a producer link two co-created transfers
 * before either has an id; the engine resolves [relatedRowKey] to the related transfer's real id
 * (created in this chunk, or in an earlier chunk of this batch) and resolves [typeName] get-or-create.
 *
 * The link is silently skipped when [relatedRowKey] resolves to no newly-created transfer — i.e. the
 * related row was deduped to an existing transfer (DUPLICATE/UPDATED) or errored. This is deliberate:
 * such a link is already redundant. On re-import the owning row and its target dedupe together, so the
 * relationship persisted by the first import still stands; nothing needs re-linking.
 */
data class BatchRelationship(
    val relatedRowKey: ImportRowKey,
    val typeName: String,
)

/**
 * A transfer to import. Account references may be [AccountRef.Existing] (resolved by the builder) or
 * [AccountRef.Local] (resolved by the engine from [ImportBatch.accountsToCreate]).
 *
 * @property rowKey Opaque per-row provenance + status-writeback key.
 * @property fromAccount The account the money leaves (the transfer's source account).
 * @property toAccount The account the money arrives in (the transfer's target account).
 * @property source Where this transfer came from (the provenance [Source]); the engine fills in the
 *   per-row detail from [rowKey] via `Source.forRow`.
 * @property attributes Transfer attributes with type ids already resolved by the builder.
 * @property relationships Relationships to existing transfers, created once this transfer's id exists.
 * @property batchRelationships Relationships to OTHER transfers created in the same batch, referenced
 *   by their [ImportRowKey]; the engine resolves each related row key to its newly-created id (in this
 *   chunk or an earlier chunk of this batch) and the type name get-or-create. This transfer becomes
 *   the primary member, the related transfer the related one. A link whose target was not newly created (deduped/errored) is
 *   skipped — see [BatchRelationship].
 * @property uniqueKey Unique-identifier dedupe key (attribute name -> value), or null for fuzzy dedupe.
 * @property fee An optional fee charged on this transaction, expanded by the engine into a linked transfer.
 */
data class ImportTransfer(
    override val source: Source,
    val rowKey: ImportRowKey? = null,
    val fromAccount: AccountRef? = null,
    val toAccount: AccountRef? = null,
    val timestamp: Instant? = null,
    val description: String = "",
    val amount: Money? = null,
    val attributes: List<NewAttribute> = emptyList(),
    val relationships: List<NewRelationship> = emptyList(),
    val batchRelationships: List<BatchRelationship> = emptyList(),
    val uniqueKey: Map<String, String>? = null,
    // API transaction id, for DedupePolicy.ApiMultiKey.
    val apiId: String? = null,
    val excludedFromBalances: Boolean = false,
    val fee: ImportFee? = null,
    /**
     * The attribute types this source reports (e.g. a CSV strategy's mapped columns), each with the
     * values it writes for that type — null when the value comes straight from the data and so could be
     * anything. When the row re-imports onto an existing transfer (UPDATED), an owned type absent from
     * [attributes] is removed if its stored value is one the source writes — how a row the source has
     * since un-deleted loses its `excluded` = "deleted in Koinly" — while the same type set by the user
     * (e.g. a manual exclusion with its own reason), the engine or another source is left alone. Empty =
     * add/change only, never remove.
     */
    val ownedAttributes: Map<AttributeTypeId, Set<String>?> = emptyMap(),
    /**
     * The amount another source would record for this same movement, when that differs from [amount]
     * because this source splits out a charge the other one folds in. A Binance withdrawal is the
     * case: the API reports the net amount and books the fee as its own transfer, while the statement
     * export reports one gross row. Amount-equality reconciliation can therefore never pair them, and
     * both get counted.
     *
     * Setting this lets the gross-vs-net rule find that existing gross leg (see
     * [DedupePolicy.ApiMultiKey]) and exclude it, keeping this source's more informative net + fee
     * pair — whose total is exactly this value, so balances are unchanged.
     */
    val reconcileGrossAmount: Money? = null,
    /** An optional conduit pass-through (e.g. Curve), expanded by the engine into a linked spend leg. */
    val passThrough: ImportPassThrough? = null,
    /** Set when the own account settled this movement in another currency; see [ImportConversion]. */
    val conversion: ImportConversion? = null,
    /**
     * When set (a conduit-spend import like Curve that named its funding card), the account that must
     * hold the matching funding leg (funding → this transfer's source conduit). Enables the
     * funding-card reconcile pass (see [DedupePolicy.FuzzyAllFields]): the row reconciles against an
     * unconsumed funding leg of the same amount+currency within the window, ignoring the merchant.
     */
    val reconcileFundingAccountId: AccountId? = null,
    /**
     * When set, this leg's counterparty is a placeholder account named after the row's own description:
     * the strategy resolved neither a rule, a persisted mapping nor a bank identity for it, so the real
     * other end is unknown. Enables the unidentified-counterparty reconcile pass (see
     * [DedupePolicy.FuzzyAllFields]): the row reconciles against an unconsumed leg of the same
     * amount+currency moving the same way through the *owned* account, whatever its counterparty — the
     * one thing this row cannot state. The account id is the placeholder itself (either side of this
     * transfer; the owned account is the other one).
     */
    val unidentifiedCounterpartyAccountId: AccountId? = null,
    /**
     * The account whose statement (or API feed) this record is: its own account, before any direction flip. The engine
     * resolves it and records it with the transfer's provenance ([com.moneymanager.domain.model.statementAccountId]),
     * which tells another import which end of this record is its own.
     */
    val statementAccount: AccountRef? = null,
    /**
     * When set, [timestamp] is only the earliest this movement can have happened and this is the latest:
     * the provider reported no real instant (Bybit's oldest deposits carry `successAt = 0`), so the
     * importer booked it at the start of the date window it was fetched in. Cross-source reconciliation
     * then matches the leg anywhere in that span instead of only near [timestamp], and treats another
     * source's precisely-timed record of the movement as the better one. The producer also stores this
     * as the `timestamp-approximate` attribute, so a later import sees it on the persisted leg.
     */
    val approximateUntil: Instant? = null,
    /**
     * The `LegGroupRule` group this transfer is the output of, when several records join into it; its observations
     * then belong to the group rather than to any one record (see [observationOwner]).
     */
    val group: ImportGroupKey? = null,
    /**
     * The slot of its owner this transfer fills: [ObservationSlot.MAIN] for the movement a record reports, or
     * [ObservationSlot.FEE] for a charge a record reports without a movement to hang it on (a trade row's fee).
     */
    val observationSlot: String = ObservationSlot.MAIN,
    /** [ImportOperation.CREATE] (default), or UPDATE/DELETE of [existingId]. */
    override val operation: ImportOperation = ImportOperation.CREATE,
    /** The transfer to UPDATE/DELETE (required for those operations). */
    val existingId: TransferId? = null,
    /** UPDATE: attribute rows to remove. */
    val deletedAttributeIds: Set<Long> = emptySet(),
    /** UPDATE: existing attribute rows to change (id -> new value). */
    val updatedAttributes: Map<Long, NewAttribute> = emptyMap(),
) : Auditable,
    WriteIntent

/** Opaque per-row provenance + status-writeback key, identifying the source row of a transfer. */
sealed interface ImportRowKey {
    data class CsvRow(
        val rowIndex: Long,
    ) : ImportRowKey

    data class ApiJsonPath(
        val requestId: ApiRequestId,
        val jsonPath: String,
    ) : ImportRowKey

    /** Provenance key for a manually-entered transfer (no source row); [index] keeps a batch's keys unique. */
    data class Manual(
        val index: Long,
    ) : ImportRowKey
}

/**
 * The unified intermediate import model. CSV and API importers build this and hand it to the central
 * import engine, which creates accounts/people/ownerships, dedupes, and bulk-writes transfers.
 */
data class ImportBatch(
    val transfers: List<ImportTransfer> = emptyList(),
    val dedupePolicy: DedupePolicy = DedupePolicy.None,
    val accountsToCreate: List<ImportAccountIntent> = emptyList(),
    val peopleToCreate: List<ImportPersonIntent> = emptyList(),
    val ownerships: List<ImportOwnershipIntent> = emptyList(),
    val categories: List<ImportCategoryIntent> = emptyList(),
    val currencies: List<ImportCurrencyIntent> = emptyList(),
    val cryptoAssets: List<ImportCryptoIntent> = emptyList(),
    val trades: List<ImportTradeIntent> = emptyList(),
    val tradeDedupePolicy: TradeDedupePolicy = TradeDedupePolicy.ExactTupleOnly,
    val orders: List<ImportOrderIntent> = emptyList(),
    val csvStrategyMutations: List<CsvStrategyMutation> = emptyList(),
    val apiStrategyMutations: List<ApiStrategyMutation> = emptyList(),
    val passThroughMutations: List<PassThroughMutation> = emptyList(),
    val holidayCalendarMutations: List<HolidayCalendarMutation> = emptyList(),
    val assetAliasMutations: List<AssetAliasMutation> = emptyList(),
    val accountMappingMutations: List<AccountMappingMutation> = emptyList(),
    val csvImportMutations: List<CsvImportMutation> = emptyList(),
    val importDirectoryMutations: List<ImportDirectoryMutation> = emptyList(),
    val apiSessionMutations: List<ApiSessionMutation> = emptyList(),
    val settings: ImportSettings? = null,
    val accountMerges: List<AccountMergeRequest> = emptyList(),
    val accountUnmerges: List<MergeId> = emptyList(),
    val personMerges: List<PersonMergeRequest> = emptyList(),
    val personUnmerges: List<MergeId> = emptyList(),
    val personAliasMutations: List<PersonAliasMutation> = emptyList(),
    /**
     * Attribute-type names to resolve (get-or-create) before anything else; the resulting ids are
     * returned in [ImportResult.attributeTypeIds]. Lets producers build [NewAttribute]s by id without
     * holding an `AttributeTypeWriteRepository` — they issue a resolve-only batch first.
     */
    val attributeTypeNames: List<String> = emptyList(),
    /** Relationship-type names to resolve (get-or-create) before the batch's relationships are written. */
    val relationshipTypeNames: List<String> = emptyList(),
    /** Required when [dedupePolicy] is [DedupePolicy.UniqueIdentifier] or [DedupePolicy.ApiMultiKey]. */
    val uniqueKeyExtractor: ExistingUniqueKeyExtractor? = null,
    /** Required when [dedupePolicy] is [DedupePolicy.ApiMultiKey]. */
    val apiIdExtractor: ExistingApiIdExtractor? = null,
    /** The strategy producing this batch, before a fresh file has its last-applied strategy recorded. */
    val strategyId: String? = null,
    /**
     * Set for an import from a reconciliation source (the strategy's `ReconciliationConfig.sourceName`):
     * the batch may only touch that source's **shadow accounts**. Name matching for [accountsToCreate]
     * considers only those accounts, every created account is tagged with the source (the
     * `reconciliation-source` attribute), and the batch fails if any transfer/trade references an
     * existing account that isn't one of them. This keeps reconciliation data out of real balances and
     * out of real imports' dedupe (which only loads transfers on the batch's own accounts).
     */
    val shadowSource: String? = null,
    /** Direct edits of trade attributes (e.g. excluding a trade from balances by hand). */
    val tradeAttributeMutations: List<TradeAttributeMutation> = emptyList(),
    /** Replaces the real-account links of shadow accounts (see `reconciliation_account_link`). */
    val reconciliationLinkMutations: List<ReconciliationLinkMutation> = emptyList(),
    /** Relationships written or deleted directly, in order, after the batch's transfers and trades. */
    val relationshipMutations: List<RelationshipMutation> = emptyList(),
    /** A person's pins and splits of observations, applied before [syncMatches] runs (#1430). */
    val observationDecisions: List<ObservationDecision> = emptyList(),
    /** Changes to what import records, groups and manual entries say, applied after everything else in the batch. */
    val observationMutations: List<ObservationMutation> = emptyList(),
    /** Rematerializes what [observationMutations] touched; required whenever there are any. */
    val materialization: MaterializationRequest? = null,
    /**
     * Re-matches the stored observations after the rest of the batch (#1428): records of one movement that today's
     * dedupe booked as a reconciled pair become one transaction with both observations, and the rows that observed the
     * transaction that goes are linked to the one that stays. Run once after a staged file's import (or a bulk run's).
     * It matches only what every write since the last sync could affect (#1712), or the whole database when the
     * matching configuration changed.
     */
    val syncMatches: Boolean = false,
    /**
     * Settles a re-run's reservations (#1430), after its run: the ids [ReservedTransactions.ids] nothing took back are
     * released (their observations and the relationships kept for them go), what the run's records no longer say goes,
     * and every id a person overrode is brought to its new merge with the overrides on top. Reported as [ImportResult.materialization].
     */
    val settle: ReservedTransactions? = null,
    /**
     * Shadow transactions of a reconciliation source to copy onto the real accounts (#1475, "Copy to Money Manager"): each
     * becomes a [Source.Reconciliation] transaction its record observes in a [ObservationSlot.copy] slot, its wallets mapped
     * through `reconciliation_account_link` ([CopyEnds]), and an end no link decides to the account the person chose for it
     * ([ReconciliationCopy.chosen]), which a re-import keeps. Every fee account a copy needs must exist. The copies come back,
     * in order, as [ImportResult.copiedTransactionIds].
     */
    val reconciliationCopies: List<ReconciliationCopy> = emptyList(),
    /**
     * The balances the batch's records report their own account holding after them (the `balance` rule action). Each
     * is the record's, whatever it books, and stored with it: a re-import updates the ones that changed and, once
     * [settle]d, deletes the ones its records no longer report.
     */
    val reportedBalances: List<ImportReportedBalance> = emptyList(),
) {
    companion object {
        /**
         * Builds a batch of direct edits (no dedup): the UI describes the exact writes it wants. Each
         * list may carry create/update/delete intents (per their [ImportOperation]); merges/unmerges are
         * their own lists.
         */
        fun manualEdits(
            transfers: List<ImportTransfer> = emptyList(),
            trades: List<ImportTradeIntent> = emptyList(),
            accounts: List<ImportAccountIntent> = emptyList(),
            people: List<ImportPersonIntent> = emptyList(),
            ownerships: List<ImportOwnershipIntent> = emptyList(),
            categories: List<ImportCategoryIntent> = emptyList(),
            currencies: List<ImportCurrencyIntent> = emptyList(),
            accountMerges: List<AccountMergeRequest> = emptyList(),
            accountUnmerges: List<MergeId> = emptyList(),
            personMerges: List<PersonMergeRequest> = emptyList(),
            personUnmerges: List<MergeId> = emptyList(),
            personAliasMutations: List<PersonAliasMutation> = emptyList(),
        ): ImportBatch =
            ImportBatch(
                transfers = transfers,
                trades = trades,
                dedupePolicy = DedupePolicy.None,
                accountsToCreate = accounts,
                peopleToCreate = people,
                ownerships = ownerships,
                categories = categories,
                currencies = currencies,
                accountMerges = accountMerges,
                accountUnmerges = accountUnmerges,
                personMerges = personMerges,
                personUnmerges = personUnmerges,
                personAliasMutations = personAliasMutations,
                // Merging moves records onto other accounts and owners, which decides what they match: the records a
                // merge now puts on one account (two sources' records of one deposit) are matched before it returns.
                syncMatches =
                    accountMerges.isNotEmpty() || accountUnmerges.isNotEmpty() || personMerges.isNotEmpty() ||
                        personUnmerges.isNotEmpty(),
            )
    }
}

/**
 * A statement's running balance: [account] held [amount] right after [record], at [timestamp]. A record reports at most
 * one, from its `balance` rule action, and the engine records it with the record's provenance.
 */
data class ImportReportedBalance(
    val record: ImportRecordKey,
    val account: AccountRef,
    val timestamp: Instant,
    val amount: Money,
    /** For a balance implied by the response rather than an individual item. */
    val sourceJsonPath: JsonPath? = null,
)
