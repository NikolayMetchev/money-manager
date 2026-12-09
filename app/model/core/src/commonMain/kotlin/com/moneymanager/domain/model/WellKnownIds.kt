package com.moneymanager.domain.model

/**
 * Stable IDs for the well-known attribute and relationship types seeded into a fresh database.
 * Importers reference these by id without a DB lookup. Defined here (db-free) so the import modules
 * can use them without depending on the database layer; the database seeds exactly these ids.
 */
object WellKnownIds {
    /** The SYSTEM device, seeded with this fixed id so seed provenance device_id is a known constant. */
    const val SYSTEM_DEVICE_ID: Long = 1

    /** "excluded" attribute type. Excluded transactions are hidden from balances. */
    const val EXCLUDED_ATTR_TYPE_ID: Long = -1

    /** "account-external-id" attribute type (e.g. counterparty.id value). */
    const val ACCOUNT_EXTERNAL_ID_ATTR_TYPE_ID: Long = -2

    /** Name of the [ACCOUNT_EXTERNAL_ID_ATTR_TYPE_ID] attribute type. */
    const val ACCOUNT_EXTERNAL_ID_ATTR_TYPE_NAME: String = "account-external-id"

    /** "built-in type" attribute type used by built-in counterparty accounts. */
    const val BUILT_IN_COUNTERPARTY_TYPE_ATTR_TYPE_ID: Long = -3

    /** "sort code" account attribute type used for personal counterparties. */
    const val ACCOUNT_SORT_CODE_ATTR_TYPE_ID: Long = -5

    /** "account number" account attribute type used for personal counterparties. */
    const val ACCOUNT_ACCOUNT_NUMBER_ATTR_TYPE_ID: Long = -6

    /** Name of the [ACCOUNT_ACCOUNT_NUMBER_ATTR_TYPE_ID] attribute type. */
    const val ACCOUNT_ACCOUNT_NUMBER_ATTR_TYPE_NAME: String = "account-account-number"

    /**
     * "counterparty-name-key" account attribute: the normalised name key used to reconcile counterparties
     * that have no stable id and no bank identity (e.g. Monzo transfers carrying only an ephemeral
     * anonuser id) onto one account across separate imports.
     */
    const val ACCOUNT_COUNTERPARTY_NAME_KEY_ATTR_TYPE_ID: Long = -7

    /**
     * "card-last4" account attribute: one or more whitespace/comma-separated regex tokens (typically the
     * last-4 digits) identifying the cards funded from this account. It is the default attribute type for
     * the generic attribute-account matcher: a CSV strategy with a
     * `com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig.fundingAttributeMatch` (or an
     * account rule with an `attributeTypeName`) matches a column
     * value against these tokens to route a conduit (e.g. Curve) spend to the funding account. Nothing in
     * code special-cases this id — it is just the built-in Curve strategy's chosen attribute type.
     */
    const val ACCOUNT_CARD_LAST4_ATTR_TYPE_ID: Long = -8

    /** Name of the [ACCOUNT_CARD_LAST4_ATTR_TYPE_ID] attribute type. */
    const val ACCOUNT_CARD_LAST4_ATTR_TYPE_NAME: String = "card-last4"

    /**
     * "reconciliation-source" account attribute: marks a **shadow account** holding data imported from a
     * reconciliation source (e.g. a Koinly export); the value is the source name. Shadow accounts are
     * only ever touched by imports through a strategy with a `ReconciliationConfig` of the same source,
     * are compared against real accounts via `reconciliation_account_link`, and should be filtered out of
     * real-money views.
     */
    const val ACCOUNT_RECONCILIATION_SOURCE_ATTR_TYPE_ID: Long = -9

    /**
     * "reconciliation-auto-link-declined" account attribute on a shadow wallet whose last link the user
     * removed: automatic linking leaves it alone, so the removal sticks. Linking it again clears it.
     */
    const val ACCOUNT_RECONCILIATION_AUTO_LINK_DECLINED_ATTR_TYPE_ID: Long = -10

    /**
     * "location" account attribute: the code of the holiday calendar (`GBLO`) whose business days the account settles
     * on, for business-day reconcile windows. An account without one is at the database's default location.
     */
    const val ACCOUNT_LOCATION_ATTR_TYPE_ID: Long = -11

    /**
     * "fee-account-for" account attribute: marks an account as the fee account of another account, whose id is the value.
     * Fees an account is charged go to the account carrying this attribute for it, and one is created only when none
     * does (`AccountMatchKey.FeeAccountOf`).
     */
    const val ACCOUNT_FEE_ACCOUNT_FOR_ATTR_TYPE_ID: Long = -12

    /**
     * "unidentified-counterparty" transfer attribute: this leg's counterparty account is only the raw
     * description the export carried (no strategy rule, persisted mapping or bank identity resolved it),
     * so the account is a placeholder standing in for whoever the real other end was. Marks the leg as
     * the one to drop when another source records the same movement against a real account — see
     * `DedupePolicy.FuzzyAllFields.unidentifiedCounterpartyAttributeTypeId`. Resolved by name
     * (get-or-create), so databases seeded before the type existed self-heal on first use.
     */
    const val UNIDENTIFIED_COUNTERPARTY_ATTR_TYPE_NAME: String = "unidentified-counterparty"

    /** That attribute's value when the transfer's source is the placeholder. */
    const val UNIDENTIFIED_SOURCE: String = "source"

    /** That attribute's value when the transfer's target is the placeholder. */
    const val UNIDENTIFIED_TARGET: String = "target"

    /**
     * Attribute type (get-or-create by name) that marks a transfer a manual-entry rule asked for an amount on;
     * its value is the entry's name.
     */
    const val MANUAL_ENTRY_ATTR_TYPE_NAME: String = "manual-entry"

    /**
     * "timestamp-approximate" transfer attribute: the provider gave no real instant for this leg, so its
     * timestamp is only the earliest it can have happened, and the value (epoch milliseconds) is the
     * latest. Cross-source reconciliation matches such a leg anywhere in that span and prefers the other
     * source's precise record of the movement. Resolved by name (get-or-create).
     */
    const val TIMESTAMP_APPROXIMATE_ATTR_TYPE_NAME: String = "timestamp-approximate"

    /** "reconciled" relationship type: the primary member mirrors the related one seen from another source. */
    const val RECONCILED_RELATIONSHIP_TYPE_ID: Long = 1

    /**
     * "reconciliation-match" relationship type: a person's statement, made on the reconciliation screen, that its
     * members (a reconciliation source's legs and the real legs they mirror, transfers or trades) record one movement.
     * Every member is a MEMBER; the members needn't agree on time or amount. A re-import rebuilds it over the
     * re-created transactions, as it does every hand-made relationship.
     */
    const val RECONCILIATION_MATCH_RELATIONSHIP_TYPE_ID: Long = 6

    /** "fee" relationship type: the primary member is the main transaction, the related one its fee transfer. */
    const val FEE_RELATIONSHIP_TYPE_ID: Long = 2

    /** The "fee" relationship type's name. */
    const val FEE_RELATIONSHIP_TYPE_NAME: String = "fee"

    /**
     * "pass-through" relationship type: the primary member is the funding leg (card → conduit), the related one the spend leg
     * (conduit → merchant) of a charge routed through a conduit account (e.g. Curve). See
     * `com.moneymanager.domain.model.passthrough.PassThroughAccount`.
     */
    const val PASS_THROUGH_RELATIONSHIP_TYPE_ID: Long = 3

    /** The name of the [PASS_THROUGH_RELATIONSHIP_TYPE_ID] type, for configs that link by name. */
    const val PASS_THROUGH_RELATIONSHIP_TYPE_NAME: String = "pass-through"

    /**
     * "reversal" relationship type (seeded id 4): the primary member is the reversing movement (a refund/cancellation)
     * and the related one the earlier movement it reverses — for pass-through rows, the two spend legs on the
     * merchant account. The engine resolves it by name (get-or-create), so databases seeded before the
     * type existed self-heal on first use.
     */
    const val REVERSAL_RELATIONSHIP_TYPE_NAME: String = "reversal"

    /** The seeded id of the [REVERSAL_RELATIONSHIP_TYPE_NAME] type, which a person's reversal links are written with. */
    const val REVERSAL_RELATIONSHIP_TYPE_ID: Long = 4

    /** The exclusion reason a person's reversal link gives both of its transfers when it excludes them. */
    const val REVERSED_EXCLUSION_REASON: String = "reversed"

    /**
     * "conversion" relationship type: the primary member is the debit leg of an asset conversion and the related one the credit
     * leg it was paired with — the shape a source books when it cannot say which credit came from
     * which debit (see `com.moneymanager.domain.model.csvstrategy.LegAssembly.ThroughAccount`). Resolved by
     * name (get-or-create), so a database seeded before the type existed self-heals on first use.
     */
    const val CONVERSION_RELATIONSHIP_TYPE_NAME: String = "conversion"

    /**
     * "breakdown" relationship type (seeded id 7): the primary member is one item of a transaction's breakdown (an
     * earnings line of a payslip, an item on a receipt) and the related one the transaction it breaks down. The
     * items are excluded from balances, as the transaction they break down already counts them: they are only
     * there to look into it.
     */
    const val BREAKDOWN_RELATIONSHIP_TYPE_ID: Long = 7

    /** The name of the [BREAKDOWN_RELATIONSHIP_TYPE_ID] type, for configs that link by name. */
    const val BREAKDOWN_RELATIONSHIP_TYPE_NAME: String = "breakdown"

    /** The exclusion reason of a breakdown item. */
    const val BREAKDOWN_EXCLUSION_REASON: String = "breakdown"

    /**
     * Attribute type (get-or-create by name) that marks a transfer as part of a payslip; its value names the
     * employment, `<employer> #<employee number>`. The Payslips tab reads it, whichever strategy (or person) booked it.
     */
    const val PAYSLIP_ATTR_TYPE_NAME: String = "payslip"

    /** Attribute type: which line of its payslip a transfer is, one of [PayslipLine]'s values. */
    const val PAYSLIP_LINE_ATTR_TYPE_NAME: String = "payslip-line"

    /** Attribute type: the tax period a payslip pays, `Week <n>` or `Month <n>`. */
    const val PAYSLIP_PERIOD_ATTR_TYPE_NAME: String = "payslip-period"

    /**
     * Attribute type that marks a transfer as one figure of a P60; its value names the employment, as
     * [PAYSLIP_ATTR_TYPE_NAME] does, so a P60 and its payslips share a key. The P60 tab reads it.
     */
    const val P60_ATTR_TYPE_NAME: String = "p60"

    /** Attribute type: which figure of its P60 a transfer is, one of [P60Line]'s values. */
    const val P60_LINE_ATTR_TYPE_NAME: String = "p60-line"

    /** Attribute type: the tax year a P60 certifies, the year its 6 April starts (`2024` for 2024-25). */
    const val P60_TAX_YEAR_ATTR_TYPE_NAME: String = "p60-tax-year"

    /** Attribute type: the tax code the P60 ends the year on. */
    const val P60_TAX_CODE_ATTR_TYPE_NAME: String = "p60-tax-code"

    /** Attribute type: the National Insurance table letter. */
    const val P60_NI_LETTER_ATTR_TYPE_NAME: String = "p60-ni-letter"

    /** Attribute type: earnings at the LEL, up to the PT and up to the UEL, `<lel>/<pt>/<uel>`. */
    const val P60_NI_BANDS_ATTR_TYPE_NAME: String = "p60-ni-bands"

    /** The exclusion reason of a P60 figure: the payslips already count it. */
    const val P60_EXCLUSION_REASON: String = "P60 annual total"
}
